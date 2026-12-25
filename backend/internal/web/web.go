package web

import (
	"bytes"
	"context"
	"crypto/sha256"
	"embed"
	"encoding/hex"
	"encoding/json"
	"html/template"
	"io/fs"
	"net/http"
	"net/url"
	"sort"
	"strings"

	"github.com/go-chi/chi/v5"
)

//go:embed landing.html invite.html legal.html static/*
var assets embed.FS

//go:embed admin.html
var rawAdminHTML []byte

var (
	landingTmpl   = template.Must(template.ParseFS(assets, "landing.html"))
	inviteTmpl    = template.Must(template.ParseFS(assets, "invite.html"))
	legalTmpl     = template.Must(template.ParseFS(assets, "legal.html"))
	assetVersion  string
	staticETags   map[string]string
	renderedAdmin []byte
	faviconICO    []byte
)

func init() {
	staticETags = make(map[string]string)
	overall := sha256.New()
	entries, err := fs.ReadDir(assets, "static")
	if err == nil {
		names := make([]string, 0, len(entries))
		for _, e := range entries {
			if !e.IsDir() {
				names = append(names, e.Name())
			}
		}
		sort.Strings(names)
		for _, name := range names {
			data, readErr := assets.ReadFile("static/" + name)
			if readErr != nil {
				continue
			}
			sum := sha256.Sum256(data)
			short := hex.EncodeToString(sum[:8])
			staticETags["/"+name] = `"` + short + `"`
			overall.Write([]byte(name))
			overall.Write(sum[:])
		}
	}
	total := overall.Sum(nil)
	assetVersion = hex.EncodeToString(total[:6])
	renderedAdmin = bytes.ReplaceAll(rawAdminHTML, []byte("__ASSET_VER__"), []byte(assetVersion))
	faviconICO, _ = assets.ReadFile("static/favicon.ico")
}

type InviteMeta struct {
	Valid     bool
	InvitedBy string
	Label     string
}

type Options struct {
	SupportEmail                     string
	AppStoreURL                      string
	PlayStoreURL                     string
	AppleTeamID                      string
	AppleBundleID                    string
	AndroidPackageName               string
	AndroidAppSHA256CertFingerprints []string
	LookupInvite                     func(ctx context.Context, token string) InviteMeta
}

type landingPageData struct {
	AssetVer             string
	AppStoreURL          string
	AppStoreIsTestFlight bool
	PlayStoreURL         string
	SupportEmail         string
	PageURL              string
	OGImageURL           string
}

type invitePageData struct {
	Token                string
	DeepLink             template.URL
	OpenAppLink          template.URL
	AssetVer             string
	AppStoreURL          string
	AppStoreIsTestFlight bool
	PlayStoreURL         string
	OGTitle              string
	OGDescription        string
	PageURL              string
	OGImageURL           string
}

type legalPageData struct {
	Title        string
	Page         string
	SupportEmail string
	AssetVer     string
}

func sanitizeHTTPURL(raw string) string {
	trimmed := strings.TrimSpace(raw)
	if trimmed == "" {
		return ""
	}
	u, err := url.Parse(trimmed)
	if err != nil || (u.Scheme != "https" && u.Scheme != "http") || strings.TrimSpace(u.Host) == "" {
		return ""
	}
	return u.String()
}

func isTestFlightURL(raw string) bool {
	u, err := url.Parse(raw)
	if err != nil {
		return false
	}
	return strings.EqualFold(u.Hostname(), "testflight.apple.com")
}

func requestOrigin(req *http.Request) string {
	host := strings.TrimSpace(strings.Split(req.Header.Get("X-Forwarded-Host"), ",")[0])
	if host == "" {
		host = strings.TrimSpace(req.Host)
	}
	if host == "" {
		return ""
	}
	scheme := strings.ToLower(strings.TrimSpace(strings.Split(req.Header.Get("X-Forwarded-Proto"), ",")[0]))
	if scheme != "http" && scheme != "https" {
		if req.TLS != nil || !strings.Contains(host, ":") {
			scheme = "https"
		} else {
			scheme = "http"
		}
	}
	return scheme + "://" + host
}

func invitePreviewCopy(meta InviteMeta) (title, description string) {
	inviter := strings.TrimSpace(meta.InvitedBy)
	label := strings.TrimSpace(meta.Label)
	if meta.Valid && inviter != "" {
		title = inviter + " invited you to Sanka"
	} else {
		title = "You're invited to Sanka"
	}
	if meta.Valid && label != "" {
		description = "Invitation: " + label + " — Join Sanka for private, consent-based location sharing with live maps, journey replay, and place alerts (Bubbles)."
	} else {
		description = "Join Sanka for private, consent-based location sharing with live maps, journey replay, place alerts (Bubbles), and zero-trust privacy."
	}
	return title, description
}

func RegisterRoutes(r chi.Router, opts Options) {
	supportEmail := strings.TrimSpace(opts.SupportEmail)
	if supportEmail == "" {
		supportEmail = "support@sanka.app"
	}
	appStoreURL := sanitizeHTTPURL(opts.AppStoreURL)
	playStoreURL := sanitizeHTTPURL(opts.PlayStoreURL)
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		fsHandler := http.StripPrefix("/static/", http.FileServer(http.FS(staticSub)))
		r.Handle("/static/*", http.HandlerFunc(func(w http.ResponseWriter, req *http.Request) {
			relPath := strings.TrimPrefix(req.URL.Path, "/static")
			if etag, ok := staticETags[relPath]; ok {
				w.Header().Set("ETag", etag)
				if req.URL.Query().Get("v") == assetVersion {
					w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
				} else {
					w.Header().Set("Cache-Control", "public, max-age=0, must-revalidate")
				}
				if req.Header.Get("If-None-Match") == etag {
					w.WriteHeader(http.StatusNotModified)
					return
				}
			} else {
				w.Header().Set("Cache-Control", "public, max-age=300, must-revalidate")
			}
			fsHandler.ServeHTTP(w, req)
		}))
	}

	serveFavicon := func(w http.ResponseWriter, req *http.Request) {
		if len(faviconICO) == 0 {
			http.NotFound(w, req)
			return
		}
		w.Header().Set("Content-Type", "image/x-icon")
		if etag, ok := staticETags["/favicon.ico"]; ok {
			w.Header().Set("ETag", etag)
			if req.URL.Query().Get("v") == assetVersion {
				w.Header().Set("Cache-Control", "public, max-age=31536000, immutable")
			} else {
				w.Header().Set("Cache-Control", "public, max-age=86400")
			}
			if req.Header.Get("If-None-Match") == etag {
				w.WriteHeader(http.StatusNotModified)
				return
			}
		} else {
			w.Header().Set("Cache-Control", "public, max-age=86400")
		}
		if req.Method == http.MethodHead {
			w.WriteHeader(http.StatusOK)
			return
		}
		_, _ = w.Write(faviconICO)
	}
	r.Get("/favicon.ico", serveFavicon)
	r.Head("/favicon.ico", serveFavicon)

	// Universal Links (iOS) & App Links (Android) for /invite/* and /join/* URLs
	appleTeamID := strings.TrimSpace(opts.AppleTeamID)
	appleBundleID := strings.TrimSpace(opts.AppleBundleID)
	if appleBundleID == "" {
		appleBundleID = "com.sanka.app"
	}
	r.Get("/.well-known/apple-app-site-association", func(w http.ResponseWriter, req *http.Request) {
		details := make([]map[string]any, 0, 1)
		if appleTeamID != "" && appleBundleID != "" {
			appID := appleTeamID + "." + appleBundleID
			details = append(details, map[string]any{
				"appIDs": []string{appID},
				"components": []map[string]string{
					{"/": "/invite/*", "comment": "Open Sanka invite links in the iOS app"},
					{"/": "/join/*", "comment": "Open Sanka group join links in the iOS app"},
				},
			})
		}
		payload := map[string]any{
			"applinks": map[string]any{
				"details": details,
			},
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Cache-Control", "public, max-age=3600")
		_ = json.NewEncoder(w).Encode(payload)
	})

	androidPkg := strings.TrimSpace(opts.AndroidPackageName)
	if androidPkg == "" {
		androidPkg = "com.sanka.app"
	}
	fingerprints := make([]string, 0, len(opts.AndroidAppSHA256CertFingerprints))
	for _, fp := range opts.AndroidAppSHA256CertFingerprints {
		if cleaned := strings.TrimSpace(fp); cleaned != "" {
			fingerprints = append(fingerprints, cleaned)
		}
	}
	r.Get("/.well-known/assetlinks.json", func(w http.ResponseWriter, req *http.Request) {
		entries := make([]map[string]any, 0, 1)
		if len(fingerprints) > 0 {
			entries = append(entries, map[string]any{
				"relation": []string{"delegate_permission/common.handle_all_urls"},
				"target": map[string]any{
					"namespace":                "android_app",
					"package_name":             androidPkg,
					"sha256_cert_fingerprints": fingerprints,
				},
			})
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Cache-Control", "public, max-age=3600")
		_ = json.NewEncoder(w).Encode(entries)
	})

	renderLegal := func(page, title string) http.HandlerFunc {
		return func(w http.ResponseWriter, req *http.Request) {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			w.Header().Set("Cache-Control", "no-store")
			_ = legalTmpl.Execute(w, legalPageData{
				Title:        title,
				Page:         page,
				SupportEmail: supportEmail,
				AssetVer:     assetVersion,
			})
		}
	}
	r.Get("/privacy", renderLegal("privacy", "Privacy Policy"))
	r.Get("/terms", renderLegal("terms", "Terms of Service"))
	r.Get("/support", renderLegal("support", "Support"))

	renderAdmin := func(w http.ResponseWriter, req *http.Request) {
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(renderedAdmin)
	}
	r.Get("/", func(w http.ResponseWriter, req *http.Request) {
		origin := requestOrigin(req)
		pageURL := origin + "/"
		ogImageURL := origin + "/static/og-image.png?v=" + assetVersion
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_ = landingTmpl.Execute(w, landingPageData{
			AssetVer:             assetVersion,
			AppStoreURL:          appStoreURL,
			AppStoreIsTestFlight: isTestFlightURL(appStoreURL),
			PlayStoreURL:         playStoreURL,
			SupportEmail:         supportEmail,
			PageURL:              pageURL,
			OGImageURL:           ogImageURL,
		})
	})
	r.Get("/admin", renderAdmin)
	r.Get("/admin/", renderAdmin)

	r.Get("/invite/{token}", func(w http.ResponseWriter, req *http.Request) {
		token := strings.TrimSpace(chi.URLParam(req, "token"))
		serverURL := requestOrigin(req)
		deepLink := "sanka://invite/" + url.PathEscape(token) + "?server=" + url.QueryEscape(serverURL)
		openAppLink := "sanka://open?server=" + url.QueryEscape(serverURL)
		var meta InviteMeta
		if opts.LookupInvite != nil {
			meta = opts.LookupInvite(req.Context(), token)
		}
		ogTitle, ogDesc := invitePreviewCopy(meta)
		pageURL := serverURL + "/invite/" + url.PathEscape(token)
		ogImageURL := serverURL + "/static/og-image.png?v=" + assetVersion

		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_ = inviteTmpl.Execute(w, invitePageData{
			Token:                token,
			DeepLink:             template.URL(deepLink),
			OpenAppLink:          template.URL(openAppLink),
			AssetVer:             assetVersion,
			AppStoreURL:          appStoreURL,
			AppStoreIsTestFlight: isTestFlightURL(appStoreURL),
			PlayStoreURL:         playStoreURL,
			OGTitle:              ogTitle,
			OGDescription:        ogDesc,
			PageURL:              pageURL,
			OGImageURL:           ogImageURL,
		})
	})
}
