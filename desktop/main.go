package main

import (
	"embed"
	"io/fs"
	"log"

	"github.com/wailsapp/wails/v2"
	"github.com/wailsapp/wails/v2/pkg/options"
	"github.com/wailsapp/wails/v2/pkg/options/assetserver"
)

//go:embed all:frontend
var assets embed.FS

func main() {
	sub, err := fs.Sub(assets, "frontend")
	if err != nil {
		log.Fatal(err)
	}
	app := NewApp()
	if err := wails.Run(&options.App{
		Title:            "easy_hijack · Avalon 精简版分发器",
		Width:            1180,
		Height:           780,
		MinWidth:         940,
		MinHeight:        620,
		DisableResize:    false,
		BackgroundColour: &options.RGBA{R: 18, G: 35, B: 43, A: 255},
		AssetServer:      &assetserver.Options{Assets: sub},
		OnStartup:        app.startup,
		OnShutdown:       app.shutdown,
		Bind:             []interface{}{app},
	}); err != nil {
		log.Fatal(err)
	}
}
