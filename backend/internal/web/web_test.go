package web

import (
	"bytes"
	"context"
	"net/http"
	"net/http/httptest"
	"regexp"
	"strings"
	"testing"

	"github.com/go-chi/chi/v5"
)

func TestPageAssets(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, Options{
		SupportEmail: "help@example.org",
		AppStoreURL:  "https://testflight.apple.com/join/2hNzeQCY",
	})
	asset := regexp.MustCompile(`(?:href|src)="(/static/[^"]+)"`)
	for _, path := range []string{"/", "/admin", "/admin/", "/invite/sample", "/privacy", "/terms", "/support"} {
		t.Run(path, func(t *testing.T) {
			page := httptest.NewRecorder()
			r.ServeHTTP(page, httptest.NewRequest(http.MethodGet, path, nil))
			body := page.Body.String()
			if page.Code != http.StatusOK || strings.Contains(body, "ZgotmplZ") {
				t.Fatalf("invalid page response for %s: %d", path, page.Code)
			}
			head, _, ok := strings.Cut(body, "</head>")
			if !ok || !strings.Contains(head, `/static/appearance.js`) || !strings.Contains(head, `/static/web.css`) {
				t.Fatal("page is missing shared appearance assets before first paint")
			}
			if !strings.Contains(head, `maximum-scale=1.0`) || !strings.Contains(head, `user-scalable=no`) {
				t.Errorf("page %s does not disable mobile viewport zoom", path)
			}
			for _, match := range asset.FindAllStringSubmatch(body, -1) {
				if !strings.Contains(match[1], "?v=") {
					t.Errorf("asset URL missing content hash query param: %s", match[1])
				}
				resp := httptest.NewRecorder()
				r.ServeHTTP(resp, httptest.NewRequest(http.MethodGet, match[1], nil))
				if resp.Code != http.StatusOK || resp.Body.Len() == 0 {
					t.Errorf("missing embedded asset: %s", match[1])
				}
				etag := resp.Header().Get("ETag")
				if etag == "" {
					t.Errorf("missing ETag header for %s", match[1])
				} else {
					cond := httptest.NewRequest(http.MethodGet, match[1], nil)
					cond.Header.Set("If-None-Match", etag)
					reval := httptest.NewRecorder()
					r.ServeHTTP(reval, cond)
					if reval.Code != http.StatusNotModified {
						t.Errorf("expected 304 Not Modified for %s, got %d", match[1], reval.Code)
					}
				}
			}
		})
	}
}

func TestInformationNavigation(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, Options{SupportEmail: "help@example.org"})
	for _, path := range []string{"/privacy", "/terms", "/support"} {
		page := httptest.NewRecorder()
		r.ServeHTTP(page, httptest.NewRequest(http.MethodGet, path, nil))
		body := page.Body.String()
		if strings.Count(body, `aria-current="page"`) != 1 || !strings.Contains(body, `href="`+path+`" aria-current="page"`) {
			t.Errorf("navigation does not identify the current page at %s", path)
		}
		if !strings.Contains(body, `href="mailto:help@example.org"`) {
			t.Errorf("missing configured support link at %s", path)
		}
		if !strings.Contains(body, "Last updated:") {
			t.Errorf("missing last-updated date at %s", path)
		}
		if !strings.Contains(body, `class="reading-toc"`) {
			t.Errorf("missing section table of contents at %s", path)
		}
	}
}

func TestLandingPage(t *testing.T) {
	t.Run("testflight default and coming soon play store", func(t *testing.T) {
		r := chi.NewRouter()
		RegisterRoutes(r, Options{
			SupportEmail: "help@example.org",
			AppStoreURL:  "https://testflight.apple.com/join/2hNzeQCY",
		})
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/", nil))
		if rec.Code != http.StatusOK {
			t.Fatalf("expected 200 OK for /, got %d", rec.Code)
		}
		body := rec.Body.String()
		for _, want := range []string{
			`href="https://testflight.apple.com/join/2hNzeQCY"`,
			"TestFlight",
			"Coming soon",
			"Google Play",
			`href="/admin"`,
			`href="/privacy"`,
			`href="/terms"`,
			`href="/support"`,
			"/static/screen-ios.webp?v=",
			"/static/screen-android.webp?v=",
		} {
			if !strings.Contains(body, want) {
				t.Errorf("landing page missing expected content %q", want)
			}
		}

		for _, shot := range []string{
			"/static/screen-ios-1x.webp",
			"/static/screen-ios.webp",
			"/static/screen-android-1x.webp",
			"/static/screen-android.webp",
			"/static/screen-ios-privacy-1x.webp",
			"/static/screen-ios-privacy.webp",
			"/static/screen-android-map-1x.webp",
			"/static/screen-android-map.webp",
		} {
			imgRec := httptest.NewRecorder()
			r.ServeHTTP(imgRec, httptest.NewRequest(http.MethodGet, shot, nil))
			if imgRec.Code != http.StatusOK || imgRec.Body.Len() == 0 {
				t.Fatalf("expected non-empty screenshot at %s, got status %d len %d", shot, imgRec.Code, imgRec.Body.Len())
			}
			if ct := imgRec.Header().Get("Content-Type"); !strings.HasPrefix(ct, "image/webp") {
				t.Errorf("expected image/webp Content-Type for %s, got %q", shot, ct)
			}
		}
	})

	t.Run("app store and google play links configured", func(t *testing.T) {
		r := chi.NewRouter()
		RegisterRoutes(r, Options{
			AppStoreURL:  "https://apps.apple.com/app/id123456789",
			PlayStoreURL: "https://play.google.com/store/apps/details?id=com.sanka.app",
		})
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/", nil))
		body := rec.Body.String()
		for _, want := range []string{
			`href="https://apps.apple.com/app/id123456789"`,
			"Download on the",
			"App Store",
			`href="https://play.google.com/store/apps/details?id=com.sanka.app"`,
			"Get it on",
			"Google Play",
		} {
			if !strings.Contains(body, want) {
				t.Errorf("configured landing page missing %q", want)
			}
		}
	})

	t.Run("public headers omit theme picker and place it in footer", func(t *testing.T) {
		r := chi.NewRouter()
		RegisterRoutes(r, Options{SupportEmail: "help@example.org"})
		headerRe := regexp.MustCompile(`(?s)<header class="public-header[^"]*">.*?</header>`)
		footerRe := regexp.MustCompile(`(?s)<footer class="public-footer">.*?</footer>`)
		for _, path := range []string{"/", "/admin", "/invite/sample", "/privacy", "/terms", "/support"} {
			rec := httptest.NewRecorder()
			r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, path, nil))
			body := rec.Body.String()
			header := headerRe.FindString(body)
			if header == "" {
				t.Errorf("%s missing public-header", path)
			} else if strings.Contains(header, `class="appearance"`) {
				t.Errorf("%s should not render theme picker inside public header", path)
			}
			footer := footerRe.FindString(body)
			if !strings.Contains(footer, `class="appearance"`) {
				t.Errorf("%s missing theme picker inside public footer", path)
			}
		}
	})

	t.Run("admin users list flags only exceptions with distinct outdated badge", func(t *testing.T) {
		r := chi.NewRouter()
		RegisterRoutes(r, Options{})
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/admin", nil))
		jsRec := httptest.NewRecorder()
		r.ServeHTTP(jsRec, httptest.NewRequest(http.MethodGet, "/static/admin.js", nil))
		if jsRec.Code != http.StatusOK || jsRec.Body.Len() == 0 {
			t.Fatalf("missing /static/admin.js asset: status %d", jsRec.Code)
		}
		body := rec.Body.String() + "\n" + jsRec.Body.String()
		for _, want := range []string{
			`userBadge("admin", "Admin")`,
			`userBadge("suspended", "Suspended")`,
			`userBadge("outdated", label`,
			`cell-quiet`,
			`placeholder="Search users"`,
			`sortButton("joined", "Joined")`,
			`sortButton("last_active", "Last active")`,
			`sortButton("version", "Version")`,
			`row-more-btn`,
			`id="userDetailModal"`,
			`USERS_PER_PAGE`,
		} {
			if !strings.Contains(body, want) {
				t.Errorf("/admin missing expected users list feature %q", want)
			}
		}
		for _, forbid := range []string{
			`userBadge("member", "Member")`,
			`userBadge("active", "Active")`,
			`userBadge("free", "Free")`,
			`Search name or @username`,
			`${mode} · v${st.version}`,
			`function enterPanel`,
		} {
			if strings.Contains(body, forbid) {
				t.Errorf("/admin should not render %q", forbid)
			}
		}

		// Dedicated dark map & dark brand mark assets instead of CSS invert/hue-rotate filter.
		darkMapRec := httptest.NewRecorder()
		r.ServeHTTP(darkMapRec, httptest.NewRequest(http.MethodGet, "/static/map-dark.svg", nil))
		if darkMapRec.Code != http.StatusOK || darkMapRec.Body.Len() == 0 {
			t.Fatalf("missing /static/map-dark.svg asset: status %d", darkMapRec.Code)
		}
		darkMarkRec := httptest.NewRecorder()
		r.ServeHTTP(darkMarkRec, httptest.NewRequest(http.MethodGet, "/static/sanka-mark-dark.svg", nil))
		if darkMarkRec.Code != http.StatusOK || darkMarkRec.Body.Len() == 0 {
			t.Fatalf("missing /static/sanka-mark-dark.svg asset: status %d", darkMarkRec.Code)
		}
		webCSSRec := httptest.NewRecorder()
		r.ServeHTTP(webCSSRec, httptest.NewRequest(http.MethodGet, "/static/web.css", nil))
		webCSS := webCSSRec.Body.String()
		if !strings.Contains(webCSS, "/static/map-dark.svg") || strings.Contains(webCSS, "hue-rotate") {
			t.Errorf("web.css should use /static/map-dark.svg instead of hue-rotate filter")
		}
		if strings.Contains(webCSS, "pinHop") {
			t.Errorf("web.css should not include logo pinHop animation")
		}
	})

	t.Run("unsafe store URLs fall back to coming soon", func(t *testing.T) {
		r := chi.NewRouter()
		RegisterRoutes(r, Options{
			AppStoreURL:  "javascript:alert(1)",
			PlayStoreURL: "none",
		})
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/", nil))
		body := rec.Body.String()
		if strings.Contains(body, "javascript:") || strings.Contains(body, `href="none"`) {
			t.Fatalf("unsafe store URL leaked into rendered HTML")
		}
		if strings.Contains(body, "store-btn-active") || strings.Count(body, `aria-disabled="true"`) != 4 {
			t.Errorf("expected all hero and CTA store buttons disabled when URLs are invalid")
		}
	})
}

func TestFavicon(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, Options{})

	rec := httptest.NewRecorder()
	r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, "/favicon.ico", nil))
	if rec.Code != http.StatusOK {
		t.Fatalf("expected 200 OK for /favicon.ico, got %d", rec.Code)
	}
	if ct := rec.Header().Get("Content-Type"); ct != "image/x-icon" {
		t.Errorf("expected image/x-icon Content-Type, got %q", ct)
	}
	if !bytes.HasPrefix(rec.Body.Bytes(), []byte{0x00, 0x00, 0x01, 0x00}) {
		t.Errorf("favicon.ico does not have a valid ICO header")
	}
	etag := rec.Header().Get("ETag")
	if etag == "" {
		t.Fatal("missing ETag header for /favicon.ico")
	}
	cond := httptest.NewRequest(http.MethodGet, "/favicon.ico", nil)
	cond.Header.Set("If-None-Match", etag)
	reval := httptest.NewRecorder()
	r.ServeHTTP(reval, cond)
	if reval.Code != http.StatusNotModified {
		t.Errorf("expected 304 Not Modified for /favicon.ico, got %d", reval.Code)
	}

	headRec := httptest.NewRecorder()
	r.ServeHTTP(headRec, httptest.NewRequest(http.MethodHead, "/favicon.ico", nil))
	if headRec.Code != http.StatusOK || headRec.Body.Len() != 0 {
		t.Errorf("expected empty 200 OK for HEAD /favicon.ico, got %d (%d bytes)", headRec.Code, headRec.Body.Len())
	}
}

func TestInviteLinkPreview(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, Options{
		AppStoreURL: "https://testflight.apple.com/join/2hNzeQCY",
		LookupInvite: func(_ context.Context, token string) InviteMeta {
			if token == "valid-tok" {
				return InviteMeta{Valid: true, InvitedBy: "Ana", Label: "Weekend Crew"}
			}
			return InviteMeta{Valid: false}
		},
	})

	t.Run("valid invite personalizes og and twitter preview tags", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "https://sanka.example/invite/valid-tok", nil)
		req.Header.Set("X-Forwarded-Proto", "https")
		req.Header.Set("X-Forwarded-Host", "sanka.example")
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, req)
		if rec.Code != http.StatusOK {
			t.Fatalf("expected 200 OK, got %d", rec.Code)
		}
		body := rec.Body.String()
		for _, want := range []string{
			`<title>Ana invited you to Sanka</title>`,
			`property="og:title" content="Ana invited you to Sanka"`,
			`name="twitter:title" content="Ana invited you to Sanka"`,
			`property="og:description" content="Invitation: Weekend Crew`,
			`property="og:url" content="https://sanka.example/invite/valid-tok"`,
			`property="og:image" content="https://sanka.example/static/og-image.png?v=`,
			`property="og:image:width" content="1200"`,
			`property="og:image:height" content="630"`,
			`name="twitter:card" content="summary_large_image"`,
			`name="twitter:image" content="https://sanka.example/static/og-image.png?v=`,
			`href="/favicon.ico?v=`,
			`href="sanka://open?server=https%3A%2F%2Fsanka.example"`,
			`href="https://testflight.apple.com/join/2hNzeQCY"`,
			`id="mobileInviteFlow"`,
			`id="showWebFallbackBtn"`,
			"Open in Sanka",
			"Ask the person who invited you for a new link.",
		} {
			if !strings.Contains(body, want) {
				t.Errorf("invite page missing link preview markup %q", want)
			}
		}
		for _, forbid := range []string{"Ask the server admin", "Copy server URL", "using this server URL", "Open invite in Sanka"} {
			if strings.Contains(body, forbid) {
				t.Errorf("invite page should not contain %q", forbid)
			}
		}

		ogRec := httptest.NewRecorder()
		r.ServeHTTP(ogRec, httptest.NewRequest(http.MethodGet, "/static/og-image.png", nil))
		if ogRec.Code != http.StatusOK || ogRec.Body.Len() == 0 {
			t.Fatalf("expected non-empty /static/og-image.png, got %d (%d bytes)", ogRec.Code, ogRec.Body.Len())
		}
		if ct := ogRec.Header().Get("Content-Type"); !strings.HasPrefix(ct, "image/png") {
			t.Errorf("expected image/png for /static/og-image.png, got %q", ct)
		}
	})

	t.Run("invalid invite uses generic fallback without leaking inviter", func(t *testing.T) {
		req := httptest.NewRequest(http.MethodGet, "https://sanka.example/invite/expired-tok", nil)
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, req)
		body := rec.Body.String()
		if !strings.Contains(body, `property="og:title" content="You&#39;re invited to Sanka"`) {
			t.Errorf("expected fallback og:title for invalid invite")
		}
		if strings.Contains(body, "Ana") {
			t.Errorf("invalid invite leaked inviter name")
		}
	})
}

func TestPlainLanguageGlossaryAndWellKnownLinks(t *testing.T) {
	r := chi.NewRouter()
	RegisterRoutes(r, Options{
		SupportEmail:                     "help@example.org",
		AppleTeamID:                      "ABC1234567",
		AppleBundleID:                    "com.sanka.app",
		AndroidPackageName:               "com.sanka.app",
		AndroidAppSHA256CertFingerprints: []string{"AA:BB:CC:DD"},
	})

	for _, path := range []string{"/", "/privacy", "/terms", "/support"} {
		rec := httptest.NewRecorder()
		r.ServeHTTP(rec, httptest.NewRequest(http.MethodGet, path, nil))
		body := rec.Body.String()
		for _, forbid := range []string{"Ghost Mode", "Quick Ghost Timer", "Server &amp; Account", "Server &amp; Build"} {
			if strings.Contains(body, forbid) {
				t.Errorf("%s should not contain legacy term %q", path, forbid)
			}
		}
	}

	landing := httptest.NewRecorder()
	r.ServeHTTP(landing, httptest.NewRequest(http.MethodGet, "/", nil))
	if !strings.Contains(landing.Body.String(), "Place alerts (Bubbles)") || !strings.Contains(landing.Body.String(), "Pause sharing anytime") {
		t.Errorf("landing page missing plain-language glossary terms")
	}

	aasa := httptest.NewRecorder()
	r.ServeHTTP(aasa, httptest.NewRequest(http.MethodGet, "/.well-known/apple-app-site-association", nil))
	if aasa.Code != http.StatusOK || !strings.Contains(aasa.Body.String(), "ABC1234567.com.sanka.app") || !strings.Contains(aasa.Body.String(), "/invite/*") {
		t.Errorf("unexpected AASA response: %d %s", aasa.Code, aasa.Body.String())
	}

	assetlinks := httptest.NewRecorder()
	r.ServeHTTP(assetlinks, httptest.NewRequest(http.MethodGet, "/.well-known/assetlinks.json", nil))
	if assetlinks.Code != http.StatusOK || !strings.Contains(assetlinks.Body.String(), "AA:BB:CC:DD") || !strings.Contains(assetlinks.Body.String(), "com.sanka.app") {
		t.Errorf("unexpected assetlinks.json response: %d %s", assetlinks.Code, assetlinks.Body.String())
	}
}
