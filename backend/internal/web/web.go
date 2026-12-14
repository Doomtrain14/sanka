package web

import (
	"embed"
	"html/template"
	"io/fs"
	"net/http"
	"net/url"
	"strings"

	"github.com/go-chi/chi/v5"
)

//go:embed invite.html static/*
var assets embed.FS

var inviteTmpl = template.Must(template.ParseFS(assets, "invite.html"))

type invitePageData struct {
	Token    string
	DeepLink template.URL
}

func RegisterRoutes(r chi.Router) {
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		r.Handle("/static/*", http.StripPrefix("/static/", http.FileServer(http.FS(staticSub))))
	}

	r.Get("/invite/{token}", func(w http.ResponseWriter, req *http.Request) {
		token := strings.TrimSpace(chi.URLParam(req, "token"))
		scheme := "https"
		if proto := req.Header.Get("X-Forwarded-Proto"); proto != "" {
			scheme = strings.Split(proto, ",")[0]
		} else if req.TLS == nil {
			scheme = "http"
		}
		serverURL := scheme + "://" + req.Host
		deepLink := "sanka://invite/" + url.PathEscape(token) + "?server=" + url.QueryEscape(serverURL)

		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_ = inviteTmpl.Execute(w, invitePageData{
			Token:    token,
			DeepLink: template.URL(deepLink),
		})
	})
}
