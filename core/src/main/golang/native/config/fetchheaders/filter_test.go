package fetchheaders

import (
	"reflect"
	"testing"
	"time"
)

func TestFilterPersistsOnlyConsumerAllowlist(t *testing.T) {
	got := Filter(map[string][]string{
		"Subscription-Userinfo": {"upload=1; download=2; total=3"},
		"X-Brand-Name":          {"Example VPN"},
		"Profile-Title":         {"Premium"},
		"Content-Disposition":   {"attachment; filename=example.yaml"},
		"Set-Cookie":            {"session=secret"},
		"Authorization":         {"Bearer secret"},
		"X-Backend-Trace":       {"account-123"},
	})

	want := map[string]string{
		"subscription-userinfo": "upload=1; download=2; total=3",
		"x-brand-name":          "Example VPN",
		"profile-title":         "Premium",
		"content-disposition":   "attachment; filename=example.yaml",
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("unexpected persisted headers: %#v", got)
	}
	if _, exists := got["set-cookie"]; exists {
		t.Fatal("Set-Cookie must never be persisted")
	}
}

// Operator policy headers must survive the snapshot: TunStackResolver and the bypass-preset offer
// read them from fetch-headers.json whenever it is fresher than the metadata sync cooldown.
func TestFilterPersistsOperatorPolicyHeaders(t *testing.T) {
	got := Filter(map[string][]string{
		"X-Network-Stack":             {"gvisor"},
		"X-Bypass-Preset":             {"ru"},
		"X-Update-On-Connect":         {"always"},
		"X-Auto-Connect":              {"boot, open"},
		"X-Subscription-Url":          {"https://new.example.com/sub/1"},
		"X-Subscription-Fallback-Url": {"https://spare.example.net/sub/1"},
		"X-Desync":                    {"deny"},
	})

	want := map[string]string{
		"x-network-stack":             "gvisor",
		"x-bypass-preset":             "ru",
		"x-update-on-connect":         "always",
		"x-auto-connect":              "boot, open",
		"x-subscription-url":          "https://new.example.com/sub/1",
		"x-subscription-fallback-url": "https://spare.example.net/sub/1",
		"x-desync":                    "deny",
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("policy headers not persisted: %#v", got)
	}
}

func TestFilterPersistsPrimaryProxyGroupHeader(t *testing.T) {
	got := Filter(map[string][]string{
		"X-Brand-Primary-Proxy-Group": {"Proxy"},
		"X-Brand-PrimaryProxyGroup":   {"Прокси"},
	})

	want := map[string]string{
		"x-brand-primary-proxy-group": "Proxy",
		"x-brand-primaryproxygroup":   "Прокси",
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("primary proxy group header not persisted: %#v", got)
	}
}

func TestFilterPersistsProxyGroupLayoutHeader(t *testing.T) {
	got := Filter(map[string][]string{
		"X-Brand-Proxy-Group-Layout": {"dropdown"},
		"X-Brand-ProxyGroupLayout":   {"tabs"},
	})

	want := map[string]string{
		"x-brand-proxy-group-layout": "dropdown",
		"x-brand-proxygrouplayout":   "tabs",
	}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("proxy group layout header not persisted: %#v", got)
	}
}

// The server groups of a mikan panel reach the UI only through the snapshot: the profile's own
// download is the one request that carries them.
func TestFilterPersistsMikanGroupsHeader(t *testing.T) {
	got := Filter(map[string][]string{
		"X-Mikan-Groups": {"base64:eyJ2IjoxLCJncm91cHMiOltdfQ=="},
	})

	want := map[string]string{"x-mikan-groups": "base64:eyJ2IjoxLCJncm91cHMiOltdfQ=="}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("server groups header not persisted: %#v", got)
	}
}

// The connections' version of the last download is what GET app/changes compares (mikan #303):
// the snapshot is the only place the app keeps it. Other X-Mikan-* headers stay out.
func TestFilterPersistsMikanConnHeader(t *testing.T) {
	got := Filter(map[string][]string{
		"X-Mikan-Conn":  {"1043.0f9e8d7c6b5a4932"},
		"X-Mikan-Other": {"unknown"},
	})

	want := map[string]string{"x-mikan-conn": "1043.0f9e8d7c6b5a4932"}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("connections' version header not persisted: %#v", got)
	}
}

// The server sections reach the picker only through the snapshot, as the server groups do: the
// profile's own download is the one request that carries them.
func TestFilterPersistsMikanSectionsHeader(t *testing.T) {
	const sections = "base64:eyJ2IjoxLCJtYWluIjoiVlBOIiwic2VjdGlvbnMiOlt7ImlkIjozLCJuYW1lIjoiRmFzdCIsImdyb3VwIjoiRmFzdCIsInByb3hpZXMiOlsiTkwgVmlzaW9uIl19XX0="
	got := Filter(map[string][]string{
		"X-Mikan-Sections": {sections},
	})

	want := map[string]string{"x-mikan-sections": sections}
	if !reflect.DeepEqual(got, want) {
		t.Fatalf("server sections header not persisted: %#v", got)
	}
}

// A mikan panel's POST app/reach takes the time of the profile the app checked: the Date of the
// answer that brought it, the panel's clock, which the snapshot keeps as IMF-fixdate.
func TestWithDateKeepsTheAnswersDate(t *testing.T) {
	fetchedAt := time.Date(2026, 12, 3, 10, 0, 7, 0, time.UTC)
	for _, date := range []string{
		"Thu, 03 Dec 2026 09:58:12 GMT",
		"Thursday, 03-Dec-26 09:58:12 GMT", // RFC 850
		"Thu Dec  3 09:58:12 2026",         // asctime
	} {
		header := map[string][]string{"Date": {date}, "X-Mikan-Conn": {"1796256000123.0f9e8d7c6b5a4932"}}
		got := Filter(WithDate(header, fetchedAt))
		want := map[string]string{"date": "Thu, 03 Dec 2026 09:58:12 GMT", "x-mikan-conn": "1796256000123.0f9e8d7c6b5a4932"}
		if !reflect.DeepEqual(got, want) {
			t.Fatalf("Date %q kept as %#v", date, got)
		}
		if !reflect.DeepEqual(header["Date"], []string{date}) {
			t.Fatalf("the answer's own headers changed: %#v", header)
		}
	}
}

// Without a Date it can read, the snapshot keeps when the download began, by the device's clock.
func TestWithDateFallsBackToTheFetch(t *testing.T) {
	fetchedAt := time.Date(2026, 12, 3, 13, 0, 7, 0, time.FixedZone("MSK", 3*3600))
	for _, header := range []map[string][]string{
		nil,
		{"Subscription-Userinfo": {"upload=1"}},
		{"Date": {"yesterday"}},
		{"Date": {}},
	} {
		if got := Filter(WithDate(header, fetchedAt))["date"]; got != "Thu, 03 Dec 2026 10:00:07 GMT" {
			t.Fatalf("%#v kept as %q", header, got)
		}
	}
}
