export const tr = /^tr(?:-|$)/i.test(navigator.language);
export const t = (en, turkish) => tr ? turkish : en;
let resolveConnection;
const channel = new Promise(resolve => { resolveConnection = resolve; });
let sequence = 0;
const requests = new Map();
function connect(event) {
  if (event.data !== "convert-offline" || event.ports.length !== 1 || (event.source && event.source !== window)) return;
  window.removeEventListener("message", connect);
  const port = event.ports[0];
  port.onmessage = ({data}) => {
    const [id, state, value] = JSON.parse(data);
    const callback = requests.get(id);
    if (callback) { requests.delete(id); callback({state, value}); }
  };
  resolveConnection(port);
}
window.addEventListener("message", connect);
export async function rpc(op, ...args) {
  let timer;
  const timeout = new Promise((_,reject) => { timer = setTimeout(() => reject(Error(t("Android connection timed out.","Android bağlantısı zaman aşımına uğradı."))),15000); });
  const port = await Promise.race([channel,timeout]).finally(()=>clearTimeout(timer));
  const id = ++sequence;
  return new Promise((resolve,reject) => {
    requests.set(id,resolve);
    try { port.postMessage(JSON.stringify([id,op,...args])); }
    catch (error) { requests.delete(id); reject(error); }
  });
}
export function el(tag, text, cls) {
  const item = document.createElement(tag);
  if (text !== undefined) item.textContent = text;
  if (cls) item.className = cls;
  return item;
}
export function button(text, click) {
  const b = el("button",text); b.type = "button";
  b.addEventListener("click",click);return b;
}
export function confirmAction(text,yes=t("Continue","Devam et")) {
  if (document.querySelector("dialog.off-confirm")) return Promise.resolve(false);
  return new Promise(resolve => {
    const d=el("dialog",undefined,"off-dialog off-confirm");
    const p=el("p",text); p.id="off-prompt"; d.setAttribute("aria-labelledby",p.id);
    d.append(p,button(t("Cancel","Vazgeç"),()=>d.close("")),button(yes,()=>d.close("yes")));
    d.onclose=()=>{const ok=d.returnValue==="yes";d.remove();resolve(ok);};
    document.body.append(d);d.showModal();
  });
}
