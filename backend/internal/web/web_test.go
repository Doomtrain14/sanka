package web

import (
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
		if strings.Count(body, `aria-disabled="true"`) != 2 {
			t.Errorf("expected both store buttons disabled when URLs are invalid")
		}
	})
}
