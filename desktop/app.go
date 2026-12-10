package main

import (
	"context"
	"encoding/json"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"

	"github.com/metty777/easy_hijack_avalon_8155/desktop/internal/hub"
	wailsRuntime "github.com/wailsapp/wails/v2/pkg/runtime"
)

// App 是暴露给前端的唯一对象（window.go.main.App.*）。
//
// 方法一律返回 JSON 字符串：前端只做 JSON.parse，不必维护生成的 wailsjs 绑定，
// 也让"无 node/无构建步骤"的前端成为可能。
type App struct {
	ctx    context.Context
	hub    *hub.Hub
	cfg    config
	cfgPath string
}

type config struct {
	Port   int    `json:"port"`
	Root   string `json:"root"`
	BaseIP string `json:"baseIP"`
}

func NewApp() *App {
	base, err := os.UserConfigDir()
	if err != nil || base == "" {
		base = os.TempDir()
	}
	dir := filepath.Join(base, "easy_hijack")
	_ = os.MkdirAll(dir, 0o755)
	return &App{
		cfgPath: filepath.Join(dir, "prefs.json"),
		cfg:     config{Port: 8090, Root: filepath.Join(dir, "www")},
	}
}

func (a *App) startup(ctx context.Context) {
	a.ctx = ctx
	a.loadConfig()
	instance, err := hub.New(a.cfg.Root)
	if err != nil {
		a.cfg.Root = filepath.Join(os.TempDir(), "easy_hijack-www")
		instance, err = hub.New(a.cfg.Root)
	}
	if err != nil {
		return
	}
	a.hub = instance
	a.hub.SetBaseIP(a.cfg.BaseIP)
	_, _ = a.hub.Start(a.cfg.Port)

	// 拖拽：Wails v2.5+ 的 OnFileDrop 直接给绝对路径（WebView 里 JS 拿不到路径）。
	wailsRuntime.OnFileDrop(ctx, func(x, y int, paths []string) {
		a.ingest(paths)
		a.emit()
	})
}

func (a *App) shutdown(ctx context.Context) {
	if a.hub != nil {
		a.hub.Stop()
	}
	a.saveConfig()
}

func (a *App) loadConfig() {
	data, err := os.ReadFile(a.cfgPath)
	if err != nil {
		return
	}
	var loaded config
	if json.Unmarshal(data, &loaded) == nil {
		if loaded.Port >= 1 && loaded.Port <= 65535 {
			a.cfg.Port = loaded.Port
		}
		if loaded.Root != "" {
			a.cfg.Root = loaded.Root
		}
		a.cfg.BaseIP = loaded.BaseIP
	}
}

func (a *App) saveConfig() {
	if a.hub != nil {
		a.cfg.Root = a.hub.Root()
	}
	data, err := json.MarshalIndent(a.cfg, "", "  ")
	if err != nil {
		return
	}
	_ = os.WriteFile(a.cfgPath, data, 0o644)
}

func (a *App) emit() {
	if a.ctx == nil {
		return
	}
	wailsRuntime.EventsEmit(a.ctx, "state", a.stateJSON())
}

func (a *App) stateJSON() string {
	if a.hub == nil {
		payload, _ := json.Marshal(map[string]any{
			"running": false,
			"error":   "服务未初始化（服务根目录不可用）",
			"files":   []any{},
		})
		return string(payload)
	}
	payload, err := json.Marshal(a.hub.State())
	if err != nil {
		return `{"running":false,"error":"状态序列化失败"}`
	}
	return string(payload)
}

// ---------------------------------------------------------------- 前端可调方法

// State 返回完整状态（JSON）。
func (a *App) State() string { return a.stateJSON() }

// AddFiles 处理"选择文件"路径（拖拽走 OnFileDrop，不经过这里）。
func (a *App) AddFiles(paths []string) string {
	skipped := a.ingest(paths)
	a.emit()
	return a.wrap(a.hub, skipped)
}

// wrap 把状态对象与"被跳过的文件"一起回给前端（state 是对象，不是字符串）。
func (a *App) wrap(state *hub.Hub, skipped []string) string {
	payload := map[string]any{"skipped": skipped}
	if state != nil {
		payload["state"] = state.State()
	} else {
		payload["state"] = map[string]any{"running": false, "files": []any{}, "error": "服务未初始化"}
	}
	data, err := json.Marshal(payload)
	if err != nil {
		return `{"skipped":["状态序列化失败"]}`
	}
	return string(data)
}

func (a *App) ingest(paths []string) []string {
	var skipped []string
	if a.hub == nil {
		return paths
	}
	for _, path := range paths {
		if _, err := a.hub.Add(path); err != nil {
			skipped = append(skipped, filepath.Base(path)+"："+err.Error())
		}
	}
	return skipped
}

// PickFiles 打开系统文件选择器（拖拽不可用时的兜底）。
func (a *App) PickFiles() string {
	if a.ctx == nil {
		return a.wrap(nil, []string{"窗口还没准备好"})
	}
	path, err := wailsRuntime.OpenFileDialog(a.ctx, wailsRuntime.OpenDialogOptions{
		Title: "选择 APK 或 install.sh",
		Filters: []wailsRuntime.FileFilter{
			{DisplayName: "APK / 脚本", Pattern: "*.apk;*.sh"},
		},
	})
	if err != nil {
		return a.wrap(a.hub, []string{err.Error()})
	}
	if path == "" {
		return a.wrap(a.hub, nil) // 用户取消，不算错误
	}
	return a.AddFiles([]string{path})
}

// SetPort 改端口并重启服务；冲突时自动顺延。
func (a *App) SetPort(port int) string {
	if a.hub != nil {
		a.hub.Stop()
		a.cfg.Port = port
		actual, err := a.hub.Start(port)
		if err != nil {
			a.cfg.Port = actual
		}
		a.saveConfig()
	}
	a.emit()
	return a.stateJSON()
}

// SetBaseIP 选择对外宣告的局域网 IP。
func (a *App) SetBaseIP(ip string) string {
	if a.hub != nil {
		a.hub.SetBaseIP(strings.TrimSpace(ip))
	}
	a.cfg.BaseIP = strings.TrimSpace(ip)
	a.saveConfig()
	a.emit()
	return a.stateJSON()
}

// ChooseRoot 换服务根目录（会重启服务）。
func (a *App) ChooseRoot() string {
	if a.ctx == nil {
		return a.stateJSON()
	}
	dir, err := wailsRuntime.OpenDirectoryDialog(a.ctx, wailsRuntime.OpenDialogOptions{Title: "选择服务根目录"})
	if err != nil || dir == "" {
		return a.stateJSON()
	}
	return a.SetRoot(dir)
}

// SetRoot 直接指定服务根目录。
func (a *App) SetRoot(dir string) string {
	if dir == "" {
		return a.stateJSON()
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return a.stateJSON()
	}
	if a.hub != nil {
		a.hub.Stop()
	}
	instance, err := hub.New(dir)
	if err != nil {
		return a.stateJSON()
	}
	a.hub = instance
	a.cfg.Root = dir
	a.hub.SetBaseIP(a.cfg.BaseIP)
	_, _ = a.hub.Start(a.cfg.Port)
	a.saveConfig()
	a.emit()
	return a.stateJSON()
}

// OpenRoot 在系统文件管理器里打开服务根目录。
func (a *App) OpenRoot() string {
	if a.hub == nil {
		return a.stateJSON()
	}
	openFolder(a.hub.Root())
	return a.stateJSON()
}

// InstallScript 返回服务根里那份 install.sh 的内容（没有就现算一份用于预览）。
func (a *App) InstallScript() string {
	if a.hub == nil {
		return ""
	}
	if data, err := os.ReadFile(a.hub.InstallPath()); err == nil {
		return string(data)
	}
	text, err := a.hub.RenderInstall("")
	if err != nil {
		return "生成失败：" + err.Error()
	}
	return text
}

// InstallCommands 返回车机控制台要手输的两条命令。
func (a *App) InstallCommands() string {
	if a.hub == nil {
		return ""
	}
	state := a.hub.State()
	if state.Base == "" {
		return "服务未启动"
	}
	return fmt.Sprintf("curl -m 900 -o /sdcard/c2/install.sh %s/install.sh\nsh /sdcard/c2/install.sh", state.Base)
}

// Restart 手动重启服务（改端口/换目录之外的自愈入口）。
func (a *App) Restart() string {
	if a.hub != nil {
		a.hub.Stop()
		if _, err := a.hub.Start(a.cfg.Port); err != nil {
			a.cfg.Port = 8090
			_, _ = a.hub.Start(8090)
		}
	}
	a.emit()
	return a.stateJSON()
}

func openFolder(dir string) {
	var cmd *exec.Cmd
	switch runtime.GOOS {
	case "darwin":
		cmd = exec.Command("open", dir)
	case "windows":
		cmd = exec.Command("explorer", dir)
	default:
		cmd = exec.Command("xdg-open", dir)
	}
	if cmd == nil {
		return
	}
	_ = cmd.Start() // 打不开就算了；前端只关心状态
}
