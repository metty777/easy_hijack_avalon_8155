package hub

import (
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"
)

func testAPK(t *testing.T) string {
	t.Helper()
	apk, err := filepath.Abs(filepath.Join("..", "..", "..", "dist", "AvalonLite-1.0-code100.apk"))
	if err != nil {
		t.Fatal(err)
	}
	if _, err := os.Stat(apk); err != nil {
		t.Skipf("没有构建产物，跳过：%v", err)
	}
	return apk
}

func TestParseManifestFromRealAPK(t *testing.T) {
	info, err := ManifestFromAPK(testAPK(t))
	if err != nil {
		t.Fatalf("解析失败：%v", err)
	}
	if info.Package != "com.autoai.appstore" {
		t.Errorf("包名 = %q，期望 com.autoai.appstore", info.Package)
	}
	if info.VersionCode != 100 {
		t.Errorf("versionCode = %d，期望 100", info.VersionCode)
	}
	if info.VersionName != "1.0-lite" {
		t.Errorf("versionName = %q，期望 1.0-lite", info.VersionName)
	}
}

func TestTemplateParity(t *testing.T) {
	embedded, err := templates.ReadFile("install.sh.tmpl")
	if err != nil {
		t.Fatal(err)
	}
	repoCopy := filepath.Join("..", "..", "..", "tools", "install.sh.tmpl")
	onDisk, err := os.ReadFile(repoCopy)
	if err != nil {
		t.Skipf("找不到 %s：%v", repoCopy, err)
	}
	if string(embedded) != string(onDisk) {
		t.Fatalf("desktop/internal/hub/install.sh.tmpl 与 tools/install.sh.tmpl 不一致——" +
			"模板只有一个真源，改完记得同步 cp 过去")
	}
}

func TestAddAndRenderInstall(t *testing.T) {
	root := t.TempDir()
	h, err := New(root)
	if err != nil {
		t.Fatal(err)
	}
	file, err := h.Add(testAPK(t))
	if err != nil {
		t.Fatalf("Add: %v", err)
	}
	if file.VersionCode != 100 || file.Package != "com.autoai.appstore" {
		t.Fatalf("元数据不对：%+v", file)
	}
	if len(file.SHA256) != 64 {
		t.Fatalf("sha256 长度 = %d", len(file.SHA256))
	}
	// 随包内置的沙发管家要被释放到服务根
	shafa, ok := h.bundledShafa()
	if !ok {
		t.Fatalf("没有从 APK 里释放出沙发管家")
	}
	if shafa.Package != ShafaPackage || shafa.Size < 1<<20 {
		t.Fatalf("沙发管家元数据不对：%+v", shafa)
	}

	text, err := h.RenderInstall("http://192.168.1.10:8090")
	if err != nil {
		t.Fatalf("RenderInstall: %v", err)
	}
	for _, want := range []string{
		`BASE="http://192.168.1.10:8090"`,
		`APK="` + file.Name + `"`,
		`VC=100`,
		file.SHA256,
		"#!/system/bin/sh",
		`cat "$L"`,
	} {
		if !strings.Contains(text, want) {
			t.Errorf("install.sh 里缺少 %q", want)
		}
	}
	if strings.Contains(text, "__") {
		t.Error("install.sh 里还有未替换的占位符")
	}
	if !strings.Contains(text, `SHAFA="`+shafa.Name+`"`) || !strings.Contains(text, shafa.SHA256) {
		t.Errorf("install.sh 没带上沙发管家")
	}
	if strings.Contains(text, "&&") {
		t.Error("install.sh 里出现了 &&（本项目硬规则：不赌 &&）")
	}
}

func TestAddBacksUpExisting(t *testing.T) {
	root := t.TempDir()
	h, _ := New(root)
	source := filepath.Join(t.TempDir(), "x.apk")
	if err := os.WriteFile(source, []byte("first"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := h.Add(source); err != nil {
		t.Fatal(err)
	}
	if _, err := h.Add(source); err != nil {
		t.Fatal(err)
	}
	entries, _ := os.ReadDir(root)
	backups := 0
	for _, e := range entries {
		if strings.Contains(e.Name(), ".bak-") {
			backups++
		}
	}
	if backups == 0 {
		t.Fatal("同名覆盖前没有备份")
	}
}

func TestAddWritesInstallShIntoRoot(t *testing.T) {
	root := t.TempDir()
	h, err := New(root)
	if err != nil {
		t.Fatal(err)
	}
	port, err := h.Start(18110)
	if err != nil {
		t.Skipf("端口不可用：%v", err)
	}
	defer h.Stop()

	file, err := h.Add(testAPK(t))
	if err != nil {
		t.Fatalf("Add: %v", err)
	}
	// 上传即生成：服务根里必须出现 install.sh，且内容与当前 APK/BASE 一致
	path := filepath.Join(root, "install.sh")
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("没有生成 %s：%v", path, err)
	}
	text := string(data)
	if !strings.Contains(text, `APK="`+file.Name+`"`) {
		t.Errorf("install.sh 里没有当前 APK 名")
	}
	if !strings.Contains(text, file.SHA256) {
		t.Errorf("install.sh 里没有当前 sha256")
	}
	if !strings.Contains(text, ":"+strconv.Itoa(port)) {
		t.Errorf("install.sh 的 BASE 没带上当前端口 %d", port)
	}
	if !strings.Contains(text, `VC=100`) {
		t.Errorf("install.sh 里没有 versionCode")
	}

	// 换 IP 要重写文件
	h.SetBaseIP("10.9.8.7")
	data, _ = os.ReadFile(path)
	if !strings.Contains(string(data), "http://10.9.8.7:"+strconv.Itoa(port)) {
		t.Errorf("换 IP 后 install.sh 没跟着重写：%s", firstLine(string(data)))
	}

	// /install.sh 必须与磁盘文件逐字一致
	server := httptest.NewServer(h)
	defer server.Close()
	resp, err := http.Get(server.URL + "/install.sh")
	if err != nil {
		t.Fatal(err)
	}
	body, _ := io.ReadAll(resp.Body)
	resp.Body.Close()
	if string(body) != string(data) {
		t.Errorf("/install.sh 与磁盘文件不一致")
	}
}

func firstLine(s string) string {
	if i := strings.IndexByte(s, '\n'); i >= 0 {
		return s[:i]
	}
	return s
}

// 助手包内置的沙发管家必须被释放到服务根，并被 install.sh 带上。
func TestBundledShafaReleased(t *testing.T) {
	root := t.TempDir()
	h, err := New(root)
	if err != nil {
		t.Fatal(err)
	}
	port, err := h.Start(18112)
	if err != nil {
		t.Skipf("端口不可用：%v", err)
	}
	defer h.Stop()

	if _, err := h.Add(testAPK(t)); err != nil {
		t.Fatal(err)
	}
	shafa, ok := h.bundledShafa()
	if !ok {
		t.Fatalf("助手包里内置的沙发管家没有被释放到服务根")
	}
	if shafa.Package != ShafaPackage || shafa.Size < 1<<20 {
		t.Fatalf("沙发管家元数据不对：%+v", shafa)
	}
	text, err := h.RenderInstall("")
	if err != nil {
		t.Fatal(err)
	}
	if !strings.Contains(text, `SHAFA="`+shafa.Name+`"`) || !strings.Contains(text, shafa.SHA256) {
		t.Fatalf("install.sh 没带上沙发管家")
	}
	if !strings.Contains(text, ":"+strconv.Itoa(port)) {
		t.Fatalf("BASE 端口不对")
	}
	// 沙发包必须能被车机下载到
	server := httptest.NewServer(h)
	defer server.Close()
	resp, err := http.Get(server.URL + "/f/" + shafa.Name)
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("沙发包下载失败：%d", resp.StatusCode)
	}
}

func TestHTTPRoutes(t *testing.T) {
	root := t.TempDir()
	h, _ := New(root)
	if _, err := h.Add(testAPK(t)); err != nil {
		t.Fatal(err)
	}
	server := httptest.NewServer(h)
	defer server.Close()

	resp, err := http.Get(server.URL + "/healthz")
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("/healthz = %d", resp.StatusCode)
	}

	resp, err = http.Get(server.URL + "/install.sh")
	if err != nil {
		t.Fatal(err)
	}
	body := make([]byte, 512)
	n, _ := resp.Body.Read(body)
	resp.Body.Close()
	if resp.StatusCode != 200 || !strings.HasPrefix(string(body[:n]), "#!/system/bin/sh") {
		t.Fatalf("/install.sh 状态 %d 首行 %q", resp.StatusCode, string(body[:n]))
	}

	resp, err = http.Get(server.URL + "/api/state")
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode != 200 {
		t.Fatalf("/api/state = %d", resp.StatusCode)
	}

	resp, err = http.Get(server.URL + "/f/../etc/passwd")
	if err != nil {
		t.Fatal(err)
	}
	resp.Body.Close()
	if resp.StatusCode == 200 {
		t.Fatal("路径穿越没有被拦住")
	}
}

func TestStartPicksNextPort(t *testing.T) {
	first, err := New(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	port, err := first.Start(18090)
	if err != nil {
		t.Skipf("端口不可用：%v", err)
	}
	defer first.Stop()

	second, _ := New(t.TempDir())
	got, err := second.Start(port)
	if err != nil {
		t.Fatalf("第二个实例应顺延端口：%v", err)
	}
	defer second.Stop()
	if got == port {
		t.Fatalf("端口冲突时没有顺延：%d", got)
	}
}
