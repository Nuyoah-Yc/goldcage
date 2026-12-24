"use strict";

const byId = id => document.getElementById(id);
const input = byId("subscription");
const viaHost = byId("via-host");
const list = byId("nodes");
const feedback = byId("feedback");
const error = byId("error");
const dashboard = byId("dashboard");
const search = byId("search");
let state = null;
let busy = false;
let refreshOnReturn = false;

function message(element, text = "") {
  element.textContent = text;
  element.hidden = !text;
}

// A provider error can include a URL with a secret token.
function safeError(text) {
  return String(text || "").replace(/https?:\/\/\S+/gi, "（链接已隐藏）").slice(0, 300);
}

function setDashboard(address) {
  dashboard.removeAttribute("href");
  dashboard.removeAttribute("title");
  dashboard.setAttribute("aria-disabled", "true");
  if (!address) return;
  try {
    const url = new URL(address, location.href);
    if (!["https:", "http:"].includes(url.protocol) || url.username || url.password) return;
    dashboard.href = url.href;
    dashboard.removeAttribute("aria-disabled");
    dashboard.title = "控制器地址 " + url.origin + "，管理密钥见 .env 中的 MIHOMO_SECRET";
  } catch {
    // Invalid dashboard links remain disabled.
  }
}

function canChooseHost() {
  return state && !state.standaloneOnly && !state.independent;
}

function selected() {
  if (!state.configured && !canChooseHost()) return null;
  if (state.mode === "host" || state.selected === "HOST") return canChooseHost() ? "HOST" : null;
  return state.selected || "AUTO";
}

function lockControls() {
  byId("reload").disabled = busy;
  input.disabled = byId("save").disabled = busy || !state;
  viaHost.disabled = busy || !state || !!state.standaloneOnly;
  byId("refresh").disabled = busy || !state?.configured;
  byId("test").disabled = busy || !state?.nodes.length;
  byId("host").disabled = busy || !canChooseHost() || !state.hostAvailable || selected() === "HOST";
  byId("auto").disabled = busy || !state?.configured || !state.nodes.length || selected() === "AUTO";
  for (const button of list.children) {
    button.disabled = busy || button.getAttribute("aria-pressed") === "true";
  }
}

function renderNodes() {
  list.replaceChildren();
  if (!state?.configured) return;
  const query = search.value.trim().toLowerCase();
  const matches = state.nodes.filter(node => node.name.toLowerCase().includes(query));
  if (byId("order").value === "delay") {
    const latency = node => node.alive && Number.isFinite(node.delay) ? node.delay : Infinity;
    matches.sort((a, b) => latency(a) - latency(b));
  }
  const fragment = document.createDocumentFragment();
  for (const node of matches) {
    const button = document.createElement("button");
    button.className = "choice";
    button.type = "button";
    button.setAttribute("aria-pressed", String(node.name === selected()));
    button.disabled = busy || node.name === selected();
    const name = document.createElement("bdi");
    name.textContent = node.name;
    const delay = document.createElement("small");
    delay.className = node.alive ? "available" : "unavailable";
    delay.textContent = !node.alive ? "无响应" :
      Number.isFinite(node.delay) ? Math.round(node.delay) + " ms" : "未测速";
    button.append(name, delay);
    button.addEventListener("click", () => choose(node.name));
    fragment.append(button);
  }
  list.append(fragment);
  message(byId("empty"), matches.length ? "" :
    state.nodes.length ? "未找到匹配的节点。" : "订阅中暂无节点，请更新订阅或检查链接。");
}

function render() {
  const {configured, hostAvailable, nodes, updated, standaloneOnly} = state;
  const independent = !canChooseHost();
  const active = selected();
  const outlet = byId("outlet");
  outlet.textContent = !active ? (configured ? "暂无可用出口" : "等待添加订阅") :
    active === "HOST" ? (hostAvailable ? "宿主机代理" : "宿主机代理不可用") :
    active === "AUTO" ? "自动选择" : active;
  outlet.parentElement.dataset.active = String(active === "HOST" ? hostAvailable :
    !!active && (independent || !state.viaHost || hostAvailable) &&
      nodes.some(node => node.alive && (active === "AUTO" || active === node.name)));

  byId("via-host-option").hidden = !!standaloneOnly;
  byId("host").hidden = independent;
  input.placeholder = configured ? "粘贴新的 HTTPS 链接以替换订阅" : "粘贴 HTTPS 订阅链接";
  byId("save").textContent = configured ? "验证并替换" : "验证并启用";
  byId("refresh").hidden = !configured;
  const date = updated && new Date(updated);
  const last = date && !Number.isNaN(date.getTime()) ?
    "上次更新 " + date.toLocaleString("zh-CN", {hour12: false}) : "订阅已保存";
  const help = byId("sub-help");
  if (configured) {
    const route = independent ? "独立运行" : "经宿主机代理";
    help.textContent = route + " · " + last + (standaloneOnly ? "" : " · 更改方式需重新提交链接");
  } else if (independent) {
    help.textContent = "当前没有网络出口。添加订阅并通过验证后，将自动选择节点。";
  } else {
    help.textContent = hostAvailable ? "未添加订阅时，继续使用宿主机代理。验证通过后自动切换到订阅节点。" :
      "宿主机代理暂不可用，请添加订阅或检查宿主机代理。";
  }
  byId("host-note").textContent = !hostAvailable ? "暂不可用" :
    active === "HOST" ? "当前使用宿主机网络代理" : "临时切换，保留已保存的订阅";
  byId("auto-note").textContent = configured ? "根据测速结果自动选择节点" : "启用订阅后可用";
  byId("host").setAttribute("aria-pressed", String(active === "HOST"));
  byId("auto").setAttribute("aria-pressed", String(active === "AUTO"));
  byId("node-section").hidden = !configured;
  byId("filters").hidden = !nodes.length;
  byId("count").textContent = nodes.filter(node => node.alive).length + " 可用 / 共 " + nodes.length + " 个";
  byId("version").textContent = state.version || "";
  setDashboard(state.dashboard);
  renderNodes();
  message(error, safeError(state.error));
}

async function request(endpoint, data, pending, success = "") {
  if (busy) return;
  busy = true;
  lockControls();
  feedback.classList.add("busy");
  message(feedback, pending);
  message(error);
  const started = Date.now();
  const timer = setInterval(() => {
    const seconds = Math.floor((Date.now() - started) / 1000);
    if (seconds >= 5) message(feedback, pending + " 已等待 " + seconds + " 秒，请稍候。");
  }, 1000);
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), data ? 300000 : 20000);
  try {
    const options = {
      cache: "no-store", credentials: "same-origin", redirect: "error", signal: controller.signal
    };
    if (data) {
      options.method = "POST";
      options.headers = {"Content-Type": "application/json", "X-GoldCage": "1"};
      options.body = JSON.stringify(data);
    }
    const response = await fetch("/api/" + endpoint, options);
    const next = await response.json().catch(() => null);
    if (!response.ok || !Array.isArray(next?.nodes)) {
      message(feedback);
      message(error, safeError(next?.error) || "管理服务未返回有效状态，请稍后刷新状态。");
      return;
    }
    if (!state || endpoint === "subscription" || state.configured !== next.configured ||
        state.viaHost !== next.viaHost || state.standaloneOnly !== next.standaloneOnly) {
      viaHost.checked = !!(next.configured && next.viaHost && !next.standaloneOnly);
    }
    state = next;
    if (endpoint === "subscription") search.value = "";
    render();
    message(feedback, state.error ? "" : success);
  } catch (failure) {
    message(feedback);
    const problem = failure.name === "AbortError" ? "等待超时。" : "无法获取管理服务的响应。";
    message(error, problem + (data ? "操作可能仍在执行，请先刷新状态再重试。" : "请检查连接并刷新状态。"));
  } finally {
    clearTimeout(timeout);
    clearInterval(timer);
    busy = false;
    if (!state) byId("outlet").textContent = "状态未知";
    feedback.classList.remove("busy");
    lockControls();
  }
}

function choose(name) {
  if (name === "HOST" && !canChooseHost()) return;
  return request("select", {name}, "正在切换出口…", "出口已切换。");
}

function load() {
  return request("state", null, "正在读取代理状态…");
}

byId("subscribe").addEventListener("submit", event => {
  event.preventDefault();
  if (busy || !state) return;
  const url = input.value.trim();
  try {
    if (!/^https:\/\//i.test(url) || !new URL(url).hostname) throw new Error();
  } catch {
    message(feedback);
    message(error, "请输入以 https:// 开头的完整订阅链接。");
    input.focus();
    return;
  }
  input.value = "";
  request("subscription", {url, viaHost: !state.standaloneOnly && viaHost.checked},
    "正在验证订阅并检测节点…", "订阅已保存并启用。");
});
byId("host").addEventListener("click", () => choose("HOST"));
byId("auto").addEventListener("click", () => choose("AUTO"));
byId("refresh").addEventListener("click", () => request("refresh", {}, "正在更新订阅并检测节点…", "订阅已更新。"));
byId("test").addEventListener("click", () => request("test", {}, "正在测试所有节点的延迟…", "测速完成。"));
byId("reload").addEventListener("click", load);
search.addEventListener("input", renderNodes);
byId("order").addEventListener("change", renderNodes);
dashboard.addEventListener("click", () => { refreshOnReturn = true; });
window.addEventListener("focus", () => {
  if (refreshOnReturn && !busy) {
    refreshOnReturn = false;
    load();
  }
});
window.addEventListener("pagehide", () => { input.value = ""; });
window.addEventListener("pageshow", event => { if (event.persisted) load(); });
load();
