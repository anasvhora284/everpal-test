#!/usr/bin/env python3
"""Live page for the ROM build on the server. Local only: http://localhost:8790"""
import json, os, subprocess, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = os.environ["BUILD_HOST"]  # user@server
REMOTE = r'''
import json, os, re, shutil, time
H = os.path.expanduser("~/")
def tail(f, n=60000):
    try:
        with open(H + f, "rb") as x:
            x.seek(0, 2); x.seek(max(0, x.tell() - n)); return x.read().decode("utf8", "replace")
    except OSError: return ""
def m(f):
    try: return os.path.getmtime(f)
    except OSError: return 0
ship = tail("luna-ship.log")
main = "shim ok" in ship and m(H + "luna-user.log") >= m("/tmp/luna-start") > 0
log = tail("luna-user.log" if main else "shim-chk.log")
end = re.search(r"^SHIP_END ?(.*)$", ship, re.M)
step = 4 if end and not end[1] else 3 if "build ok" in ship else 2 if "shim ok" in ship else 1
p = re.findall(r"\[ *(\d+)% (\d+)/(\d+)(?: ([^\]]*?) remaining)?\]", log)
p = p[-1] if p else None
if step == 2 and not main: p = None
lines = [re.sub(r"\x1b\[[0-9;]*m", "", l).strip()[:220] for l in re.split(r"[\r\n]", log)]
print(json.dumps(dict(step=step, failed=end[1] if end else "", p=p and dict(pct=int(p[0]), done=int(p[1]), total=int(p[2]), left=p[3]),
    load=os.getloadavg()[0], cpus=os.cpu_count(), free=shutil.disk_usage("/").free // 10**9,
    log=[l for l in lines if l][-14:], start=m("/tmp/luna-v11.sh"), now=time.time())))
'''
cache, stamp, lock = {"error": "Connecting to the build server"}, 0.0, threading.Lock()

def status():
    global cache, stamp
    with lock:
        if time.time() - stamp > 8:
            try:
                r = subprocess.run(["ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", HOST, "python3 -I -"],
                                   input=REMOTE, capture_output=True, text=True, timeout=25)
                cache = json.loads(r.stdout)
            except (subprocess.TimeoutExpired, ValueError):
                cache = {**cache, "error": "Cannot reach the build server, trying again"}
            stamp = time.time()
        return cache

PAGE = r'''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>v11 build</title>
<style>
:root{--bg:#f3f5f1;--card:#fff;--ink:#1a201b;--mut:#5c675e;--line:#dce2da;--acc:#1f7a4d;--soft:#d5ebdd;--bad:#b3261e}
@media(prefers-color-scheme:dark){:root{--bg:#111512;--card:#1a201c;--ink:#e7ece7;--mut:#9aa69c;--line:#2b342e;--acc:#6fd49c;--soft:#22402f;--bad:#ff9a90}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.5 system-ui,sans-serif}
main{max-width:760px;margin:auto;padding:32px 20px 48px}h1{font-size:20px;margin:0}.sub{color:var(--mut);margin:2px 0 28px}
.big{font-size:clamp(64px,17vw,112px);font-weight:700;line-height:1;letter-spacing:-.04em;font-variant-numeric:tabular-nums}
.now{font-size:18px;margin:10px 0 16px}.bar{height:14px;border-radius:7px;background:var(--soft);overflow:hidden}.bar i{display:block;height:100%;width:0;background:var(--acc);border-radius:7px;transition:width .6s}
ol{list-style:none;margin:28px 0;padding:0;border-top:1px solid var(--line)}li{display:flex;justify-content:space-between;gap:16px;padding:11px 0;border-bottom:1px solid var(--line);color:var(--mut)}
li.on{color:var(--ink);font-weight:600}li.ok{color:var(--ink)}li span:last-child{color:var(--acc)}
.facts{display:flex;flex-wrap:wrap;gap:8px 28px;color:var(--mut);margin-bottom:20px}.facts b{color:var(--ink);font-variant-numeric:tabular-nums}
pre{margin:0;background:var(--card);border:1px solid var(--line);border-radius:10px;padding:14px;font:12.5px/1.6 ui-monospace,monospace;overflow-x:auto;min-height:150px}
button{font:inherit;background:var(--card);color:var(--ink);border:1px solid var(--line);border-radius:8px;padding:8px 14px;cursor:pointer;margin:20px 0}button:focus-visible{outline:3px solid var(--acc)}
.bad{color:var(--bad)}@media(prefers-reduced-motion:reduce){.bar i{transition:none}}
</style><main><h1>Lunaris 3.15 v11 for everpal</h1><p class="sub" id="sub" role="status">Connecting to the build server</p>
<div class="big" id="pct">–</div><p class="now" id="now"></p><div class="bar"><i id="bar"></i></div><ol id="steps"></ol>
<div class="facts" id="facts"></div><pre id="log"></pre><button id="ask">Notify me when it finishes</button></main>
<script>
const $=i=>document.getElementById(i),S=["Source and compile check","Chrome video fix","Main ROM build","Checks on the finished ROM"];let told=false;
$("ask").onclick=async()=>{if(!("Notification"in window))return;const p=await Notification.requestPermission();$("ask").textContent=p==="granted"?"You will be notified. Keep this tab open.":"Notifications are blocked in this browser"};
function show(d){
 if(d.step===undefined){$("sub").textContent=d.error;return}
 const p=d.p,done=d.step===4,bad=d.failed;
 $("sub").textContent=d.error||"Updated "+new Date(d.now*1000).toLocaleTimeString();$("sub").className="sub"+(d.error?" bad":"");
 const prep=d.step===2&&(!p||p.total<5000);
 const pc=done?100:d.step===3||prep?null:p?p.pct:null;
 $("pct").textContent=bad?"Stopped":done?"Done":pc===null?"…":pc+"%";$("pct").className="big"+(bad?" bad":"");$("bar").style.width=(pc===null?(d.step===3?100:0):pc)+"%";
 $("now").textContent=bad?d.failed:done?"The ROM is built and passed its checks.":S[d.step]+(prep?", preparing. The percentage appears once compiling starts.":"")+(p&&p.left&&!prep?", about "+p.left+" left for this step":"");
 $("steps").replaceChildren(...S.map((t,i)=>{const l=document.createElement("li"),a=document.createElement("span"),b=document.createElement("span");a.textContent=t;b.textContent=i<d.step?"Done":i===d.step?(bad?"Stopped":"Running"):"";l.className=i<d.step?"ok":i===d.step?"on":"";l.append(a,b);return l}));
 const f=[["Files",p?p.done.toLocaleString()+" of "+p.total.toLocaleString():"–"],["CPU load",d.load.toFixed(0)+" on "+d.cpus+" cores"],["Disk free",d.free+" GB"]];
 $("facts").replaceChildren(...f.map(([k,v])=>{const s=document.createElement("span"),b=document.createElement("b");b.textContent=v;s.append(k+" ",b);return s}));
 $("log").textContent=d.log.join("\n");document.title=(bad?"Stopped":done?"Done":pc===null?"…":pc+"%")+" · v11 build";
 if((done||bad)&&!told){told=true;if("Notification"in window&&Notification.permission==="granted")new Notification(bad?"v11 build stopped":"v11 build is ready")}
}
async function tick(){try{show(await(await fetch("status")).json())}catch(e){$("sub").textContent="This page lost its connection to the PC"}setTimeout(tick,10000)}tick();
</script></html>'''

class H(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/": kind, body = "text/html; charset=utf-8", PAGE.encode()
        elif self.path == "/status": kind, body = "application/json", json.dumps(status()).encode()
        else: return self.send_error(404)
        self.send_response(200); self.send_header("Content-Type", kind); self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(body))); self.end_headers(); self.wfile.write(body)
    def log_message(self, *a): pass

if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", 8790), H).serve_forever()
