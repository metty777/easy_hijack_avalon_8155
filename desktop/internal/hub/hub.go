// Package hub 是桌面端的核心：一个只面向局域网的静态发布服务。
//
//	GET /               状态 JSON（浏览器/调试用）
//	GET /api/state      同上
//	GET /healthz        存活探针
//	GET /install.sh     按当前服务根里的 APK 现算生成
//	GET /f/<name>       下载文件（支持 Range，车机 curl 大包也能断点）
//
// 只监听、不主动连车；车机在工程模式控制台 curl 拉取。无鉴权（局域网一次性装机场景）。
package hub

import (
	"archive/zip"
	"crypto/sha256"
	"embed"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

//go:embed install.sh.tmpl
var templates embed.FS

// File 是服务根里的一个可下载文件。
type File struct {
	Name        string `json:"name"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256"`
	Package     string `json:"package"`
	VersionCode int    `json:"versionCode"`
	VersionName string `json:"versionName"`
	IsAPK       bool   `json:"isApk"`
	ModTime     int64  `json:"modTime"`
}

// State 是前端一次性拿到的全部状态。
type State struct {
	Running    bool     `json:"running"`
	Port       int      `json:"port"`
	Root       string   `json:"root"`
	Base       string   `json:"base"`
	IPs        []string `json:"ips"`
	Files      []File   `json:"files"`
	Install    string   `json:"install"`  // 预计的 install.sh 地址
	Error      string   `json:"error"`    // 服务启停/文件操作的最后一条错误
	LastAction string   `json:"lastAction"`
}

type cached struct {
	size    int64
	modTime int64
	sha     string
	pkg     string
	vc      int
	vn      string
}

// Hub 持有服务根目录与 HTTP 服务。
type Hub struct {
	mu      sync.Mutex
	root    string
	port    int
	baseIP  string
	server  *http.Server
	listener net.Listener
	cache   map[string]cached
	err     string
	last    string
}

// New 准备服务根目录（不存在就建）。
func New(root string) (*Hub, error) {
	if root == "" {
		return nil, errors.New("服务根目录为空")
	}
	if err := os.MkdirAll(root, 0o755); err != nil {
		return nil, fmt.Errorf("创建服务根目录失败：%w", err)
	}
	return &Hub{root: root, cache: map[string]cached{}}, nil
}

// Root 返回服务根目录。
func (h *Hub) Root() string {
	h.mu.Lock()
	defer h.mu.Unlock()
	return h.root
}

// SetBaseIP 固定对外宣告的 IP（前端选择局域网地址后调用）。
func (h *Hub) SetBaseIP(ip string) {
	h.mu.Lock()
	h.baseIP = strings.TrimSpace(ip)
	h.mu.Unlock()
	// 选了新 IP → 重写 install.sh
	_ = h.SyncInstall()
}

// Start 在 [port, port+9] 里找第一个可用端口并起服务；返回实际端口。
func (h *Hub) Start(port int) (int, error) {
	h.mu.Lock()
	if h.listener != nil {
		actual := h.port
		h.mu.Unlock()
		return actual, nil
	}
	h.mu.Unlock()

	if port <= 0 || port > 65535 {
		port = 8090
	}
	var lastErr error
	for candidate := port; candidate < port+10 && candidate <= 65535; candidate++ {
		ln, err := net.Listen("tcp", fmt.Sprintf("0.0.0.0:%d", candidate))
		if err != nil {
			lastErr = err
			continue
		}
		h.mu.Lock()
		h.listener = ln
		h.port = candidate
		h.err = ""
		h.last = "服务已启动"
		h.server = &http.Server{Handler: h, ReadHeaderTimeout: 15 * time.Second}
		srv := h.server
		h.mu.Unlock()
		go func() {
			if serveErr := srv.Serve(ln); serveErr != nil && !errors.Is(serveErr, http.ErrServerClosed) {
				h.mu.Lock()
				h.err = serveErr.Error()
				h.mu.Unlock()
			}
		}()
		// 端口变了 → install.sh 里的 BASE 也得跟着变
		_ = h.SyncInstall()
		return candidate, nil
	}
	h.mu.Lock()
	h.err = "端口 " + strconv.Itoa(port) + "–" + strconv.Itoa(port+9) + " 全被占用"
	h.mu.Unlock()
	return 0, fmt.Errorf("没有可用端口：%v", lastErr)
}

// Stop 停服务（幂等）。
func (h *Hub) Stop() {
	h.mu.Lock()
	srv, ln := h.server, h.listener
	h.server, h.listener = nil, nil
	h.mu.Unlock()
	if srv != nil {
		_ = srv.Close()
	}
	if ln != nil {
		_ = ln.Close()
	}
}

// Add 把一个文件复制进服务根（同名先备份 .bak-<时间戳>），返回其元数据。
func (h *Hub) Add(src string) (File, error) {
	info, err := os.Stat(src)
	if err != nil {
		return File{}, err
	}
	if info.IsDir() {
		return File{}, errors.New("请拖入 APK 或 .sh 文件，不要拖目录")
	}
	name := filepath.Base(src)
	if name == "" || name == "." || name == string(filepath.Separator) {
		return File{}, errors.New("文件名不合法")
	}
	lower := strings.ToLower(name)
	if !strings.HasSuffix(lower, ".apk") && !strings.HasSuffix(lower, ".sh") {
		return File{}, errors.New("只接受 .apk 或 .sh")
	}

	h.mu.Lock()
	root := h.root
	h.mu.Unlock()

	dst := filepath.Join(root, name)
	if _, err := os.Stat(dst); err == nil {
		backup := dst + ".bak-" + strconv.FormatInt(time.Now().Unix(), 10)
		if err := copyFile(dst, backup); err != nil {
			return File{}, fmt.Errorf("备份旧文件失败：%w", err)
		}
	}
	if err := copyFile(src, dst); err != nil {
		return File{}, fmt.Errorf("写入服务根失败：%w", err)
	}
	h.mu.Lock()
	h.cache = map[string]cached{}
	h.last = "已加入 " + name
	h.err = ""
	h.mu.Unlock()

	if strings.HasSuffix(lower, ".apk") {
		// 随包内置的沙发管家释放到服务根（车机装完助手后由 install.sh 一起装）
		h.extractBundled(dst)
	}

	file, err := h.describe(dst)
	if err != nil {
		return File{}, err
	}
	if file.IsAPK {
		// 上传即生成：把 install.sh 按模板渲染好放进服务根目录（磁盘上就是真文件）
		if err := h.SyncInstall(); err != nil {
			h.mu.Lock()
			h.err = "install.sh 生成失败：" + err.Error()
			h.mu.Unlock()
		} else {
			h.mu.Lock()
			h.last = "已加入 " + name + "，并生成 install.sh"
			h.mu.Unlock()
		}
	}
	return file, nil
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o644)
	if err != nil {
		return err
	}
	defer out.Close()
	_, err = io.Copy(out, in)
	return err
}

func (h *Hub) describe(path string) (File, error) {
	info, err := os.Stat(path)
	if err != nil {
		return File{}, err
	}
	name := filepath.Base(path)
	isAPK := strings.HasSuffix(strings.ToLower(name), ".apk")

	h.mu.Lock()
	hit, ok := h.cache[name]
	h.mu.Unlock()
	if ok && hit.size == info.Size() && hit.modTime == info.ModTime().UnixNano() {
		return File{Name: name, Size: hit.size, SHA256: hit.sha, Package: hit.pkg,
			VersionCode: hit.vc, VersionName: hit.vn, IsAPK: isAPK,
			ModTime: info.ModTime().Unix()}, nil
	}

	sum, err := sha256File(path)
	if err != nil {
		return File{}, err
	}
	entry := cached{size: info.Size(), modTime: info.ModTime().UnixNano(), sha: sum}
	if isAPK {
		if manifest, err := ManifestFromAPK(path); err == nil {
			entry.pkg = manifest.Package
			entry.vc = manifest.VersionCode
			entry.vn = manifest.VersionName
		}
	}
	h.mu.Lock()
	h.cache[name] = entry
	h.mu.Unlock()
	return File{Name: name, Size: entry.size, SHA256: entry.sha, Package: entry.pkg,
		VersionCode: entry.vc, VersionName: entry.vn, IsAPK: isAPK, ModTime: info.ModTime().Unix()}, nil
}

// ManifestFromAPK 读 APK 里的 AndroidManifest.xml 并解析。
func ManifestFromAPK(apkPath string) (*ManifestInfo, error) {
	archive, err := zip.OpenReader(apkPath)
	if err != nil {
		return nil, err
	}
	defer archive.Close()
	for _, entry := range archive.File {
		if entry.Name != "AndroidManifest.xml" {
			continue
		}
		reader, err := entry.Open()
		if err != nil {
			return nil, err
		}
		data, err := io.ReadAll(io.LimitReader(reader, 8<<20))
		reader.Close()
		if err != nil {
			return nil, err
		}
		return ParseManifest(data)
	}
	return nil, errors.New("APK 里没有 AndroidManifest.xml")
}

func sha256File(path string) (string, error) {
	f, err := os.Open(path)
	if err != nil {
		return "", err
	}
	defer f.Close()
	digest := sha256.New()
	if _, err := io.Copy(digest, f); err != nil {
		return "", err
	}
	return hex.EncodeToString(digest.Sum(nil)), nil
}

// errNoAPK 表示服务根里还没有 APK（此时不该有 install.sh）。
var errNoAPK = errors.New("服务根里还没有 APK：先把 APK 拖进窗口")

// AssistantPackage 是车上那把应用的包名（身份铁律）。
const AssistantPackage = "com.autoai.appstore"

// ShafaPackage 是随包内置的沙发管家。
const ShafaPackage = "com.shafa.markethd"

// extractBundled 把 APK 里 assets/bundled-apks/*.apk 释放到服务根（同名同大小则跳过）。
func (h *Hub) extractBundled(apkPath string) []string {
	archive, err := zip.OpenReader(apkPath)
	if err != nil {
		return nil
	}
	defer archive.Close()
	root := h.Root()
	var out []string
	for _, entry := range archive.File {
		if !strings.HasPrefix(entry.Name, "assets/bundled-apks/") ||
			!strings.HasSuffix(strings.ToLower(entry.Name), ".apk") {
			continue
		}
		name := filepath.Base(entry.Name)
		dst := filepath.Join(root, name)
		if info, statErr := os.Stat(dst); statErr == nil && uint64(info.Size()) == entry.UncompressedSize64 {
			out = append(out, name)
			continue
		}
		reader, openErr := entry.Open()
		if openErr != nil {
			continue
		}
		target, createErr := os.OpenFile(dst, os.O_CREATE|os.O_TRUNC|os.O_WRONLY, 0o644)
		if createErr != nil {
			reader.Close()
			continue
		}
		_, copyErr := io.Copy(target, reader)
		target.Close()
		reader.Close()
		if copyErr == nil {
			out = append(out, name)
		}
	}
	return out
}

// installAPK 返回 install.sh 要装的那个包：优先包名 = com.autoai.appstore，其次最新。
func (h *Hub) installAPK() (File, error) {
	files, err := h.Files()
	if err != nil {
		return File{}, err
	}
	var newest File
	found, assistant := false, false
	for _, f := range files {
		if !f.IsAPK {
			continue
		}
		if f.Package == AssistantPackage {
			return f, nil
		}
		if !found || f.ModTime > newest.ModTime {
			newest, found = f, true
		}
	}
	_ = assistant
	if !found {
		return File{}, errNoAPK
	}
	return newest, nil
}

// bundledShafa 返回服务根里的沙发管家：优先用随包释放出来的那份，其次用户自己拖进来的。
func (h *Hub) bundledShafa() (File, bool) {
	files, err := h.Files()
	if err != nil {
		return File{}, false
	}
	for _, f := range files {
		if f.IsAPK && f.Package == ShafaPackage {
			return f, true
		}
	}
	return File{}, false
}

// Files 列出服务根里的可下载文件（新的在前）。
func (h *Hub) Files() ([]File, error) {
	h.mu.Lock()
	root := h.root
	h.mu.Unlock()
	entries, err := os.ReadDir(root)
	if err != nil {
		return nil, err
	}
	out := make([]File, 0, len(entries))
	for _, entry := range entries {
		if entry.IsDir() {
			continue
		}
		name := entry.Name()
		if strings.Contains(name, ".bak-") {
			continue
		}
		lower := strings.ToLower(name)
		if !strings.HasSuffix(lower, ".apk") && !strings.HasSuffix(lower, ".sh") {
			continue
		}
		if f, err := h.describe(filepath.Join(root, name)); err == nil {
			out = append(out, f)
		}
	}
	sort.Slice(out, func(i, j int) bool { return out[i].ModTime > out[j].ModTime })
	return out, nil
}

// BaseIPs 列出本机所有非回环 IPv4（前端让用户点选）。
func BaseIPs() []string {
	var out []string
	addrs, err := net.InterfaceAddrs()
	if err != nil {
		return out
	}
	for _, addr := range addrs {
		if ipnet, ok := addr.(*net.IPNet); ok && !ipnet.IP.IsLoopback() {
			if v4 := ipnet.IP.To4(); v4 != nil {
				out = append(out, v4.String())
			}
		}
	}
	sort.Strings(out)
	return out
}

// Base 返回车机该用的地址（用户选过就用手选的，否则第一个局域网 IP）。
func (h *Hub) Base() string {
	h.mu.Lock()
	ip, port := h.baseIP, h.port
	h.mu.Unlock()
	if port == 0 {
		return ""
	}
	if ip == "" {
		ips := BaseIPs()
		if len(ips) > 0 {
			ip = ips[0]
		} else {
			ip = "127.0.0.1"
		}
	}
	return "http://" + ip + ":" + strconv.Itoa(port)
}

// RenderInstall 用模板生成 install.sh（每次现算，换 IP/换包都不用改文件）。
func (h *Hub) RenderInstall(base string) (string, error) {
	apk, err := h.installAPK()
	if err != nil {
		return "", err
	}
	if apk.VersionCode <= 0 {
		return "", errors.New("读不出这个 APK 的 versionCode（不是标准 APK？）")
	}
	if base == "" {
		base = h.Base()
	}
	template, err := templates.ReadFile("install.sh.tmpl")
	if err != nil {
		return "", err
	}
	shafaName, shafaSize, shafaSHA := "", "0", ""
	if shafa, ok := h.bundledShafa(); ok {
		shafaName, shafaSize, shafaSHA = shafa.Name, strconv.FormatInt(shafa.Size, 10), shafa.SHA256
	}
	text := string(template)
	replacer := strings.NewReplacer(
		"__BASE__", strings.TrimRight(base, "/"),
		"__APK__", apk.Name,
		"__SZ__", strconv.FormatInt(apk.Size, 10),
		"__SHA__", apk.SHA256,
		"__VC__", strconv.Itoa(apk.VersionCode),
		"__SHAFA__", shafaName,
		"__SHAFA_SZ__", shafaSize,
		"__SHAFA_SHA__", shafaSHA,
	)
	text = replacer.Replace(text)
	if strings.Contains(text, "__") {
		return "", errors.New("模板里有未替换的占位符")
	}
	return text, nil
}

// InstallName 是自动生成进服务根的那个文件名。
const InstallName = "install.sh"

// InstallPath 返回服务根里 install.sh 的绝对路径。
func (h *Hub) InstallPath() string {
	return filepath.Join(h.Root(), InstallName)
}

// SyncInstall 按当前 APK + 当前 BASE 重新渲染 install.sh 并写进服务根目录。
//
// 这是「上传即生成」的落点：Add() 收下 APK、Start() 拿到端口、SetBaseIP() 换了地址，
// 三处都会调它，所以磁盘上那份永远与当前服务面一致；车机 curl /install.sh 拿到的就是它。
func (h *Hub) SyncInstall() error {
	base := h.Base()
	if base == "" {
		return nil // 服务还没起，等 Start() 再来一次
	}
	// 自愈：服务根里有助手 APK 但内置沙发管家还没释放（上次异常退出）→ 补一次
	if apk, err := h.installAPK(); err == nil {
		h.extractBundled(filepath.Join(h.Root(), apk.Name))
	}
	text, err := h.RenderInstall(base)
	if err != nil {
		// 没有 APK：清掉可能过期的旧文件，别让车机装到上一个包
		if errors.Is(err, errNoAPK) {
			_ = os.Remove(h.InstallPath())
		}
		return err
	}
	path := h.InstallPath()
	tmp := path + ".tmp"
	if err := os.WriteFile(tmp, []byte(text), 0o644); err != nil {
		return err
	}
	return os.Rename(tmp, path)
}

// State 组装前端要的全部状态。
func (h *Hub) State() State {
	h.mu.Lock()
	running := h.listener != nil
	port := h.port
	root := h.root
	errText := h.err
	last := h.last
	h.mu.Unlock()

	files, fileErr := h.Files()
	state := State{Running: running, Port: port, Root: root, IPs: BaseIPs(),
		Files: files, Error: errText, LastAction: last}
	if fileErr != nil {
		state.Error = fileErr.Error()
	}
	if running {
		state.Base = h.Base()
		state.Install = state.Base + "/install.sh"
	}
	return state
}

// ServeHTTP 实现上面注释里的路由。
func (h *Hub) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	path := r.URL.Path
	switch {
	case path == "/healthz":
		w.Header().Set("Content-Type", "text/plain; charset=utf-8")
		_, _ = w.Write([]byte("ok\n"))
		return
	case path == "/" || path == "/api/state":
		payload, err := json.MarshalIndent(h.State(), "", "  ")
		if err != nil {
			http.Error(w, err.Error(), http.StatusInternalServerError)
			return
		}
		w.Header().Set("Content-Type", "application/json; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(payload)
		return
	case path == "/install.sh":
		// 服务根里那份就是唯一真源（Add/Start/SetBaseIP 都会重写它）；
		// 万一还没生成（例如有人手工删了），现算一份兜底。
		body, err := os.ReadFile(h.InstallPath())
		if err != nil {
			text, renderErr := h.RenderInstall("")
			if renderErr != nil {
				http.Error(w, renderErr.Error()+"\n", http.StatusNotFound)
				return
			}
			body = []byte(text)
		}
		w.Header().Set("Content-Type", "text/x-shellscript; charset=utf-8")
		w.Header().Set("Cache-Control", "no-store")
		_, _ = w.Write(body)
		return
	case strings.HasPrefix(path, "/f/"):
		name := filepath.Base(strings.TrimPrefix(path, "/f/"))
		if name == "" || name == "." || name == ".." || name == "/" {
			http.NotFound(w, r)
			return
		}
		h.mu.Lock()
		root := h.root
		h.mu.Unlock()
		target := filepath.Join(root, name)
		info, err := os.Stat(target)
		if err != nil || info.IsDir() {
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("Content-Disposition", "attachment; filename=\""+name+"\"")
		http.ServeFile(w, r, target)
		return
	}
	http.NotFound(w, r)
}

// 保证 fs 被引用（embed.FS 的语义检查在编译期，这里避免 import 抖动）。
var _ fs.FS = os.DirFS(".")
