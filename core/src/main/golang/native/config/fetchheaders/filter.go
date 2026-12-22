package fetchheaders

import (
	"net/http"
	"strings"
	"time"
)

var allowlist = map[string]struct{}{
	"support-url": {}, "x-support-url": {}, "support_url": {},
	"profile-support-url": {}, "subscription-support-url": {}, "support": {},
	"profile-title": {}, "subscription-title": {}, "x-subscription-title": {},
	"display-name": {}, "x-display-name": {}, "subscription-display-name": {},
	"content-disposition":  {},
	"profile-web-page-url": {}, "subscription-web-page": {}, "x-subscription-web-page": {},
	"profile-update-interval": {}, "update-interval": {}, "x-profile-update-interval": {},
	"announce": {}, "announcement": {}, "x-announce": {}, "x-announcement": {},
	"announce-url": {}, "announcement-url": {}, "x-announce-url": {}, "x-announcement-url": {},
	"subscription-userinfo": {},
	"share-links":           {}, "share_links": {}, "x-share-links": {}, "x-share-links-policy": {},
	"x-hwid-active": {}, "x-hwid-not-supported": {}, "x-hwid-max-devices-reached": {}, "x-hwid-limit": {},
	// Operator policy headers consumed by SubscriptionMetadata.parseHeaders (TunStackResolver /
	// bypass-preset offer). They were missing here, so the 6h snapshot path parsed them as absent
	// and the policy only ever landed on a live GET.
	"x-network-stack": {}, "network-stack": {}, "x-networkstack": {}, "x-networkstack-enabled": {},
	"x-bypass-preset": {}, "bypass-preset": {}, "bypass_preset": {},
	"x-desync":           {},
	"x-branding-enabled": {},
	"x-brand-name":       {}, "x-brand-tagline": {}, "x-brand-logo-url": {}, "x-brand-logo-light-url": {},
	"x-brand-accent-color": {}, "x-brand-website-url": {}, "x-brand-support-url": {},
	"x-brand-telegram-url": {}, "x-brand-bot-url": {}, "x-brand-privacy-url": {},
	"x-brand-terms-url": {}, "x-brand-help-url": {}, "x-brand-status-url": {},
	"x-brand-renew-url": {}, "x-brand-cabinet-url": {}, "x-brand-user-display-name": {},
	"x-brand-greeting": {}, "x-brand-hide-routing": {}, "x-brand-hide-global-mode": {},
	"x-brand-show-operator-tab": {}, "x-brand-lock-config-script": {},
	"x-brand-primary-proxy-group": {}, "x-brand-primaryproxygroup": {},
	"x-brand-proxy-group-layout": {}, "x-brand-proxygrouplayout": {},
	// A mikan panel's server groups (MikanGroups.kt), sent to the app that asks for them with
	// X-Mikan-Features: groups.
	"x-mikan-groups": {},
	// A mikan panel's connections' version (MikanPanel.kt), sent to the app that asks for it with
	// X-Mikan-Features: conn; GET app/changes compares it.
	"x-mikan-conn": {},
	// A mikan panel's server sections (MikanSections.kt): their groups' order and names in the
	// picker, and the main group a pick in one of them points there. Sent to the app that asks for
	// them with X-Mikan-Features: sections.
	"x-mikan-sections": {},
	// X-Update-On-Connect: always: refetch the subscription on every connect
	// (ProfileReceiver.updateOnConnect).
	"x-update-on-connect": {},
	// X-Auto-Connect: the operator's default for connecting on boot / on app open
	// (AutoConnectPolicy).
	"x-auto-connect": {},
	// X-Subscription-Url / X-Subscription-Fallback-Url: the operator moves the subscription
	// to another address (SubscriptionUrlMigration).
	"x-subscription-url": {}, "x-subscription-fallback-url": {},
	// When the profile was made, by the panel's clock (WithDate): a mikan panel's POST app/reach
	// takes it as the time of the profile the app checked (MikanPanel.kt).
	"date": {},
}

func Filter(header map[string][]string) map[string]string {
	flat := make(map[string]string)
	for key, values := range header {
		lowerKey := strings.ToLower(key)
		if _, allowed := allowlist[lowerKey]; !allowed || len(values) == 0 {
			continue
		}
		flat[lowerKey] = strings.Join(values, ", ")
	}
	return flat
}

// WithDate is header with the Date a kept answer holds: its own when it reads as an HTTP-date,
// else fetchedAt, the device's clock when the download began, as a recipient adds one to an
// answer without it that it keeps (RFC 9110, 6.6.1). Either is written as IMF-fixdate. header
// itself is left as it is.
func WithDate(header map[string][]string, fetchedAt time.Time) map[string][]string {
	date := fetchedAt
	dated := make(map[string][]string, len(header)+1)
	for key, values := range header {
		if !strings.EqualFold(key, "Date") {
			dated[key] = values
			continue
		}
		if len(values) > 0 {
			if t, err := http.ParseTime(values[0]); err == nil {
				date = t
			}
		}
	}
	dated["Date"] = []string{date.UTC().Format(http.TimeFormat)}
	return dated
}
