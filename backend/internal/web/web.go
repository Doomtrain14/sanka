package web

import (
	"embed"
	"html/template"
	"io/fs"
	"net/http"

	"github.com/go-chi/chi/v5"
)

//go:embed invite.html static/*
var assets embed.FS

var inviteTmpl = template.Must(template.ParseFS(assets, "invite.html"))

func RegisterRoutes(r chi.Router) {
	staticSub, err := fs.Sub(assets, "static")
	if err == nil {
		r.Handle("/static/*", http.StripPrefix("/static/", http.FileServer(http.FS(staticSub))))
	}

	r.Get("/invite/{token}", func(w http.ResponseWriter, req *http.Request) {
		token := chi.URLParam(req, "token")
		w.Header().Set("Content-Type", "text/html; charset=utf-8")
		_ = inviteTmpl.Execute(w, map[string]string{
			"Token":    token,
			"DeepLink": "sanka://invite/" + token,
		})
	})
}
