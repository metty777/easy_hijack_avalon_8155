"use strict";

const $ = (id) => document.getElementById(id);
const rt = window.runtime || {};

function api() {
  return (window.go && window.go.main && window.go.main.App) || null;
}

function call(name, ...args) {
  const bound = api();
  if (!bound || typeof bound[name] !== "function") {
    return Promise.reject(new Error("Wails 运行时未就绪"));
  }
  return Promise.resolve(bound[name](...args));
}

function parse(raw) {
  if (typeof raw !== "string") return raw || {};
  try {
    return JSON.parse(raw);
  } catch (err) {
    return {};
  }
}

const state = {
  data: { running: false, files: [], ips: [] },
  selectedIP: "",
};

/* ---------------------------------------------------------------- 渲染 */

function render(data, skipped) {
  if (!data) return;
  state.data = data;
  const running = !!data.running;

  const pill = $("pill");
  pill.classList.toggle("on", running);
  pill.classList.toggle("off", !running);
  $("pillText").textContent = running
    ? "服务运行中 · " + (data.base || "")
    : "服务未启动";

  $("rootPath").textContent = data.root || "—";

  renderIPs(data.ips || [], data.base || "");
  renderFiles(data.files || [], data.base || "");
  renderCommands(data.base || "");

  renderReady(data);
  $("port").value = data.port || 8090;
  $("base").textContent = data.base || "—";
  if (skipped && skipped.length) {
    setAction("有文件被跳过：" + skipped.join("；"));
  } else if (data.error) {
    setAction(data.error);
  } else if (data.lastAction) {
    setAction(data.lastAction);
  }
}

function renderReady(data) {
  const box = $("ready");
  if (!box) return;
  const apk = (data.files || []).find((f) => f.isApk);
  if (apk) {
    box.classList.add("done");
    box.textContent = "✓ 已按模板生成 install.sh → " + (data.root || "") + "/install.sh";
  } else {
    box.classList.remove("done");
    box.textContent = "② 拖入 APK 后，这里会自动出现装车命令";
  }
}

function renderIPs(ips, base) {
  const box = $("ips");
  box.innerHTML = "";
  if (!ips.length) {
    const empty = document.createElement("div");
    empty.className = "ip empty";
    empty.textContent = "没有可用的局域网地址（先连上 Wi-Fi）";
    box.appendChild(empty);
    return;
  }
  const active = state.selectedIP || ips.find((ip) => base.includes(ip)) || ips[0];
  ips.forEach((ip) => {
    const chip = document.createElement("div");
    chip.className = "ip" + (ip === active ? " sel" : "");
    chip.textContent = ip;
    chip.onclick = () => {
      state.selectedIP = ip;
      call("SetBaseIP", ip).then((raw) => render(parse(raw))).catch(showError);
    };
    box.appendChild(chip);
  });
}

function fmtSize(bytes) {
  if (bytes >= 1048576) return (bytes / 1048576).toFixed(1) + " MB";
  return Math.ceil(bytes / 1024) + " KB";
}

function renderFiles(files, base) {
  const box = $("files");
  box.innerHTML = "";
  if (!files.length) {
    const empty = document.createElement("div");
    empty.className = "empty";
    empty.textContent = "还没有文件 —— 把 APK 拖进来";
    box.appendChild(empty);
    return;
  }
  files.forEach((f) => {
    const row = document.createElement("div");
    row.className = "file";

    const icon = document.createElement("div");
    icon.className = "icon";
    icon.textContent = f.isApk ? "APK" : "SH";
    row.appendChild(icon);

    const info = document.createElement("div");
    const name = document.createElement("div");
    name.className = "name";
    name.textContent = f.name;
    info.appendChild(name);

    const meta = document.createElement("div");
    meta.className = "meta";
    const parts = [fmtSize(f.size)];
    if (f.isApk) {
      parts.push(f.package || "包名未知");
      if (f.versionCode) parts.push("vc" + f.versionCode);
      if (f.versionName) parts.push(f.versionName);
    }
    parts.push("sha256 " + (f.sha256 || "").slice(0, 12) + "…");
    meta.textContent = parts.join(" · ");
    info.appendChild(meta);
    row.appendChild(info);

    const spacer = document.createElement("div");
    spacer.className = "spacer";
    row.appendChild(spacer);

    if (f.isApk && f.package === "com.autoai.appstore") {
      const badge = document.createElement("span");
      badge.className = "badge";
      badge.textContent = "install.sh 目标";
      row.appendChild(badge);
    } else if (f.package === "com.shafa.markethd") {
      const badge = document.createElement("span");
      badge.className = "badge";
      badge.textContent = "随助手一起装";
      row.appendChild(badge);
    }

    if (base) {
      const link = document.createElement("a");
      link.href = base + "/f/" + encodeURIComponent(f.name);
      link.target = "_blank";
      link.rel = "noreferrer";
      link.textContent = "下载";
      row.appendChild(link);
    }
    box.appendChild(row);
  });
}

function renderCommands(base) {
  $("cmds").textContent = base
    ? 'curl -m 900 -o /sdcard/c2/install.sh ' + base + '/install.sh\nsh /sdcard/c2/install.sh'
    : "服务未启动，命令暂不可用";
}

function setAction(text) {
  $("action").textContent = text || "";
}

function showError(err) {
  setAction("出错了：" + (err && err.message ? err.message : String(err)));
}

/* ---------------------------------------------------------------- 交互 */

function boot() {
  if (rt.EventsOn) {
    rt.EventsOn("state", (payload) => render(parse(payload)));
  }
  call("State").then((raw) => render(parse(raw))).catch((err) => {
    setAction("无法连接后端：" + err.message);
  });

  $("pick").onclick = () =>
    call("PickFiles").then((raw) => {
      const out = parse(raw);
      render(out.state, out.skipped);
    }).catch(showError);

  $("applyPort").onclick = () => {
    const port = parseInt($("port").value, 10) || 8090;
    call("SetPort", port).then((raw) => render(parse(raw))).catch(showError);
  };

  $("copy").onclick = async () => {
    const text = $("cmds").textContent || "";
    try {
      await navigator.clipboard.writeText(text);
      setAction("两条命令已复制，去车机控制台逐条粘贴");
    } catch (err) {
      setAction("复制失败，请手动选中");
    }
  };

  $("preview").onclick = () =>
    call("InstallScript").then((text) => {
      $("viewerText").textContent = text || "（还没有 APK）";
      const dialog = $("viewer");
      if (dialog.showModal) dialog.showModal();
    }).catch(showError);

  $("closeViewer").onclick = () => $("viewer").close();
  $("root").onclick = () => call("OpenRoot").catch(showError);
  $("restart").onclick = () => call("Restart").then((raw) => render(parse(raw))).catch(showError);

  // 拖拽视觉反馈（真正的路径由 Wails 的 OnFileDrop 抛过来）
  const drop = $("drop");
  ["dragenter", "dragover"].forEach((name) => {
    document.addEventListener(name, (e) => {
      e.preventDefault();
      drop.classList.add("hot");
    });
  });
  ["dragleave", "drop"].forEach((name) => {
    document.addEventListener(name, (e) => {
      e.preventDefault();
      if (name === "dragleave" && e.relatedTarget) return;
      drop.classList.remove("hot");
    });
  });
}

document.addEventListener("DOMContentLoaded", boot);
