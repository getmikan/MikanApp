package desync

import (
	"context"
	"encoding/json"
	"fmt"
	"net"
	"net/http"
	"net/http/httptest"
	"testing"
	"time"

	"github.com/metacubex/mihomo/adapter"
	"github.com/metacubex/mihomo/config"
	C "github.com/metacubex/mihomo/constant"
)

func TestCollectStatus(t *testing.T) {
	d, err := adapter.ParseProxy(map[string]any{"name": "dy", "type": "desync", "tlsrec": "1+s", "split": "1"})
	if err != nil {
		t.Fatal(err)
	}
	direct, err := adapter.ParseProxy(map[string]any{"name": "plain", "type": "direct"})
	if err != nil {
		t.Fatal(err)
	}
	st := collectStatus(map[string]C.Proxy{"dy": d, "plain": direct, "DIRECT": direct}, nil)
	if len(st.Proxies) != 1 || st.Proxies[0].Name != "dy" || st.Proxies[0].Provider != "" {
		t.Fatalf("status = %+v", st)
	}
	var obj struct {
		Strategy string `json:"strategy"`
		TCP      struct {
			TLSRec []string `json:"tlsrec"`
			Split  []string `json:"split"`
			Fake   any      `json:"fake"`
		} `json:"tcp"`
		UDP any `json:"udp"`
	}
	if err := json.Unmarshal(st.Proxies[0].Desync, &obj); err != nil {
		t.Fatal(err)
	}
	if obj.Strategy != "static" || len(obj.TCP.TLSRec) != 1 || obj.TCP.TLSRec[0] != "1+s" ||
		len(obj.TCP.Split) != 1 || obj.TCP.Split[0] != "1" || obj.TCP.Fake != nil || obj.UDP != nil {
		t.Fatalf("desync object = %s", st.Proxies[0].Desync)
	}
	if st.Proxies[0].DNSFallbacks != nil || st.Proxies[0].UDPDiagnostics != nil {
		t.Fatalf("diagnostics without dns-fallback / udp: %+v", st.Proxies[0])
	}

	b, err := json.Marshal(collectStatus(nil, nil))
	if err != nil || string(b) != `{"proxies":[],"routes":[]}` {
		t.Fatalf("empty status = %s, %v", b, err)
	}
}

func TestCollectStatusDNSFallback(t *testing.T) {
	d, err := adapter.ParseProxy(map[string]any{"name": "dy", "type": "desync", "tlsrec": "1+s", "dns-fallback": true})
	if err != nil {
		t.Fatal(err)
	}
	st := collectStatus(map[string]C.Proxy{"dy": d}, nil)
	if len(st.Proxies) != 1 || st.Proxies[0].DNSFallbacks == nil || *st.Proxies[0].DNSFallbacks != 0 {
		t.Fatalf("status = %+v", st)
	}
}

// Citrus reports the udp diagnostics inside its desync object; the status
// passes them on as udpDiagnostics.
func TestCollectStatusUDPDiagnostics(t *testing.T) {
	d, err := adapter.ParseProxy(map[string]any{
		"name": "du", "type": "desync", "tlsrec": "1+s",
		"udp": map[string]any{"ttl": 3, "repeats": 2},
	})
	if err != nil {
		t.Fatal(err)
	}
	st := collectStatus(map[string]C.Proxy{"du": d}, nil)
	if len(st.Proxies) != 1 || st.Proxies[0].DNSFallbacks != nil {
		t.Fatalf("status = %+v", st)
	}
	var udp struct {
		TTL      int            `json:"ttl"`
		Repeats  int            `json:"repeats"`
		Counters map[string]any `json:"counters"`
		Activity []any          `json:"activity"`
	}
	if err := json.Unmarshal(st.Proxies[0].UDPDiagnostics, &udp); err != nil {
		t.Fatalf("udpDiagnostics = %s: %v", st.Proxies[0].UDPDiagnostics, err)
	}
	if udp.TTL != 3 || udp.Repeats != 2 || udp.Counters == nil {
		t.Fatalf("udpDiagnostics = %s", st.Proxies[0].UDPDiagnostics)
	}
}

// The routes of an automatic profile, read off the engine's own parse of the
// generated YAML: one per fallback group, using its first candidate before
// any check ran.
func TestCollectStatusRoutes(t *testing.T) {
	c := Presets()
	if len(autoCandidates(c)) < 2 {
		t.Skip("no automatic selection on this host")
	}
	y, err := generateConfig(Request{Services: []string{"youtube", "discord"}}, c)
	if err != nil {
		t.Fatal(err)
	}
	raw, err := config.UnmarshalRawConfig([]byte(y))
	if err != nil {
		t.Fatal(err)
	}
	cfg, err := config.ParseRawConfig(raw)
	if err != nil {
		t.Fatal(err)
	}
	st := collectStatus(cfg.Proxies, nil)
	if len(st.Routes) != 2 || st.Routes[0].Name != "desync-discord" || st.Routes[1].Name != "desync-youtube" ||
		st.Routes[1].Now != candidateName("desync-youtube", AutoCandidates[0]) {
		t.Fatalf("routes = %+v", st.Routes)
	}
	if len(st.Proxies) != 2*len(autoCandidates(c)) {
		t.Fatalf("proxies = %d", len(st.Proxies))
	}
}

// Route health from the engine's own URL tests: a route whose candidates
// reach the test URL is working; one whose candidates all failed is checked
// and not working (needs a VPN); one never tested is not checked.
func TestCollectStatusRouteHealth(t *testing.T) {
	srv := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, _ *http.Request) {
		w.WriteHeader(http.StatusNoContent)
	}))
	defer srv.Close()
	ln, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	closed := "http://" + ln.Addr().String() + "/"
	ln.Close()

	y := fmt.Sprintf(`
proxies:
  - {name: a, type: desync, tlsrec: 1+s}
  - {name: b, type: desync, tlsrec: 3+s}
proxy-groups:
  - {name: up, type: fallback, proxies: [a, b], url: %q, interval: 600, lazy: true}
  - {name: down, type: fallback, proxies: [a, b], url: %q, interval: 600, lazy: true}
  - {name: untested, type: fallback, proxies: [a, b], url: "http://untested.invalid/", interval: 600, lazy: true}
rules:
  - MATCH,DIRECT
`, srv.URL+"/", closed)
	raw, err := config.UnmarshalRawConfig([]byte(y))
	if err != nil {
		t.Fatal(err)
	}
	cfg, err := config.ParseRawConfig(raw)
	if err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	for _, url := range []string{srv.URL + "/", closed} {
		for _, name := range []string{"a", "b"} {
			_, _ = cfg.Proxies[name].URLTest(ctx, url, nil)
		}
	}

	got := map[string]RouteStatus{}
	for _, r := range collectStatus(cfg.Proxies, nil).Routes {
		got[r.Name] = r
	}
	if r := got["up"]; !r.Checked || !r.Working {
		t.Errorf("up = %+v", r)
	}
	if r := got["down"]; !r.Checked || r.Working {
		t.Errorf("down = %+v", r)
	}
	if r := got["untested"]; r.Checked || r.Working {
		t.Errorf("untested = %+v", r)
	}
}
