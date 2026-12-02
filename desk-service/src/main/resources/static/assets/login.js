async function prepareLogin() {
  const message = document.querySelector("#message");
  const flags = new URLSearchParams(location.search);
  if (flags.has("error")) message.textContent = "账号或密码错误，请重试。";
  if (flags.has("expired")) message.textContent = "登录已过期，请重新登录。";
  try {
    const response = await fetch("/session/csrf", {cache: "no-store"});
    if (!response.ok) throw new Error();
    document.querySelector("#csrf").value = (await response.json()).token;
    document.querySelector("#submit").disabled = false;
  } catch {
    message.textContent = "暂时无法连接服务，请刷新页面重试。";
  }
}
prepareLogin();
