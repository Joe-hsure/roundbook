const $ = selector => document.querySelector(selector);
let csrf;

async function request(url, options = {}) {
  const response = await fetch(url, {...options, cache: "no-store"});
  if (response.status === 401 || response.status === 403 || response.redirected) {
    location.replace("/login.html?expired");
    throw new Error("请重新登录。");
  }
  if (!response.ok) {
    const messages = {400: "请检查输入格式。", 404: "没有找到这张巡检卡。", 503: "卡片服务暂时不可用，请稍后重试。"};
    throw new Error(messages[response.status] || "操作失败，请稍后重试。");
  }
  return response.json();
}

async function submit(form, status, action) {
  const button = form.querySelector("button");
  button.disabled = true;
  status.textContent = "处理中…";
  try {
    await action();
  } catch (error) {
    status.textContent = error instanceof TypeError ? "网络连接中断，请稍后重试。" : error.message;
  } finally {
    button.disabled = false;
  }
}

$("#instruction").addEventListener("input", event => {
  $("#count").textContent = event.target.value.length + " / 240";
});
$("#create").addEventListener("submit", event => {
  event.preventDefault();
  const instruction = $("#instruction").value.trim();
  const status = $("#create-status");
  if (!instruction) { status.textContent = "请输入巡检指令。"; return; }
  submit(event.currentTarget, status, async () => {
    const card = await request("/cards", {method: "POST",
      headers: {"Content-Type": "application/json", [csrf.headerName]: csrf.token},
      body: JSON.stringify({instruction})});
    $("#card-id").value = card.id;
    $("#result").hidden = true;
    $("#lookup-status").textContent = "";
    $("#create").reset();
    $("#count").textContent = "0 / 240";
    status.textContent = "已创建，卡片 ID 已填入查询栏。";
    $("#card-id").focus();
  });
});
$("#lookup").addEventListener("submit", event => {
  event.preventDefault();
  const status = $("#lookup-status");
  const id = $("#card-id").value.trim();
  $("#result").hidden = true;
  if (!/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(id)) {
    status.textContent = "请输入完整的 UUID。"; return;
  }
  submit(event.currentTarget, status, async () => {
    const card = await request("/lookup/" + encodeURIComponent(id));
    $("#result-text").textContent = card.instruction;
    $("#result-id").textContent = card.id;
    $("#source").textContent = card.source === "redis" ? "Redis 缓存" : "卡片服务";
    $("#result").hidden = false;
    status.textContent = "查询成功。";
  });
});

async function initialize() {
  try {
    csrf = await request("/session/csrf");
    $("#logout input").value = csrf.token;
    document.querySelectorAll("form button").forEach(button => { button.disabled = false; });
  } catch {
    $("#connection").textContent = "工作台连接失败，请刷新重试。";
  }
}
window.addEventListener("pageshow", event => { if (event.persisted) location.reload(); });
initialize();
