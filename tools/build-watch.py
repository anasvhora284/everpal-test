#!/usr/bin/env python3
"""Live page for the ROM builds on the server. Local only: http://localhost:8790"""
import json, os, subprocess, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HOST = os.environ["BUILD_HOST"]  # user@server
# name, main log, its end marker, build logs (newest is shown), upload log, output folder
JOBS = [
    ["LineageOS 23.0 user build", "los23-user.log", "LOS_END", ["los23-user-pre.log", "los23-user-build.log"], "luna-uplosuser.log", "los23-user-20261229"],
    ["Lunaris 3.15 v16", "luna-ship16.log", "SHIP_END", ["luna-user.log"], "luna-up16.log", "lunaris-user-3.15-v16"],
]
EARLIER = [["LineageOS 23.0 test build", "luna-uplos.log"], ["Lunaris 3.15 v15", "luna-up15.log"]]
REMOTE = r'''
import glob, json, os, re, shutil, time
H = os.path.expanduser("~/")
def tail(f, n=60000):
    try:
        with open(H + f, "rb") as x:
            x.seek(0, 2); x.seek(max(0, x.tell() - n)); return x.read().decode("utf8", "replace")
    except OSError: return ""
def m(f):
    try: return os.path.getmtime(H + f)
    except OSError: return 0
def clean(t, n):
    t = re.sub(r"\x1b\[[0-9;]*m", "", t)
    return [l.strip()[:240] for l in re.split(r"[\r\n]", t) if l.strip()][-n:]
def sending():
    out = {}
    for d in glob.glob("/proc/[0-9]*"):
        try:
            if open(d + "/comm").read().strip() != "curl": continue
            for fd in os.listdir(d + "/fd"):
                p = os.readlink(d + "/fd/" + fd)
                if "/everpal-zips/" in p:
                    pos = int(re.search(r"pos:\s*(\d+)", open(d + "/fdinfo/" + fd).read())[1])
                    out[p] = [pos, os.path.getsize(p)]
        except (OSError, TypeError): pass
    return out
def links(f):
    return [dict(file=a, md5=b, url=c) for a, b, c in re.findall(r"^UP_OK (\S+) ([0-9a-f]{32}) (https://gofile\.io/\S+)$", tail(f), re.M)]
sent, jobs = sending(), []
for name, main, mark, builds, up, folder in JOBS:
    log, uplog = tail(main), tail(up)
    newest = max(builds, key=m)
    fresh = m(newest) >= m(main) - 86400 and log
    end = re.search("^" + mark + r" ?(.*)$", log, re.M)
    upend = re.search(r"^UP_END ?(.*)$", uplog, re.M)
    failed = ""
    if end and not end[1].startswith("ok"): failed = end[1] or "The build stopped"
    elif upend and ("UP_FAIL" in uplog or upend[1] != "done"): failed = "Upload: " + upend[1]
    built = "\nbuild ok" in "\n" + log
    step = 0 if not log else 4 if upend else 3 if end else 2 if built else 1
    b = tail(newest) if fresh else ""
    p = re.findall(r"\[ *(\d+)% (\d+)/(\d+)(?: ([^\]]*?) remaining)?\]", b)
    p = p[-1] if p else None
    jobs.append(dict(name=name, step=step, failed=failed, links=links(up), start=0,
        p=p and dict(pct=int(p[0]), done=int(p[1]), total=int(p[2]), left=p[3]), stage=newest.endswith("pre.log"),
        up=[dict(file=os.path.basename(k), pos=v[0], size=v[1]) for k, v in sent.items() if "/" + folder + "/" in k],
        out=dict(build=clean(b, 200), checks=clean(log, 120), upload=clean(uplog, 40))))
print(json.dumps(dict(jobs=jobs, earlier=[dict(name=n, links=links(f)) for n, f in EARLIER],
    load=os.getloadavg()[0], cpus=os.cpu_count(), free=shutil.disk_usage("/").free // 10**9, now=time.time())))
'''
REMOTE = f"JOBS, EARLIER = {JOBS!r}, {EARLIER!r}\n" + REMOTE
cache, stamp, lock = {"error": "Connecting to the build server"}, 0.0, threading.Lock()

def status():
    global cache, stamp
    with lock:
        if time.time() - stamp > 5:
            try:
                r = subprocess.run(["ssh", "-o", "BatchMode=yes", "-o", "ConnectTimeout=10", HOST, "python3 -I -"],
                                   input=REMOTE, capture_output=True, text=True, timeout=25)
                cache = json.loads(r.stdout)
            except (subprocess.TimeoutExpired, ValueError):
                cache = {**cache, "error": "Cannot reach the build server, trying again"}
            stamp = time.time()
        return cache

PAGE = r'''<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>everpal builds</title>
<style>
:root{--bg:#f3f5f1;--card:#fff;--ink:#1a201b;--mut:#5c675e;--line:#dce2da;--acc:#1f7a4d;--soft:#d5ebdd;--bad:#b3261e}
@media(prefers-color-scheme:dark){:root{--bg:#111512;--card:#1a201c;--ink:#e7ece7;--mut:#9aa69c;--line:#2b342e;--acc:#6fd49c;--soft:#22402f;--bad:#ff9a90}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:16px/1.5 system-ui,sans-serif}
main{max-width:860px;margin:auto;padding:32px 20px 56px}h1{font-size:20px;margin:0}h2{font-size:18px;margin:0}.sub{color:var(--mut);margin:2px 0 16px}
.facts{display:flex;flex-wrap:wrap;gap:8px 28px;color:var(--mut);margin-bottom:28px;align-items:center}.facts b{color:var(--ink);font-variant-numeric:tabular-nums}
section{border-top:1px solid var(--line);padding:26px 0 30px}
.top{display:flex;justify-content:space-between;align-items:end;gap:16px}.big{font-size:clamp(40px,9vw,64px);font-weight:700;line-height:1;letter-spacing:-.03em;font-variant-numeric:tabular-nums}
.now{margin:6px 0 12px;color:var(--mut)}.bar{height:12px;border-radius:6px;background:var(--soft);overflow:hidden}.bar i{display:block;height:100%;width:0;background:var(--acc);border-radius:6px;transition:width .6s}
ol{list-style:none;display:flex;flex-wrap:wrap;gap:4px 22px;margin:14px 0;padding:0;color:var(--mut)}li.on{color:var(--ink);font-weight:600}li.ok{color:var(--acc)}
.up{margin:10px 0}.up .bar{height:8px}.up p,.dl p{margin:0 0 4px;overflow-wrap:anywhere}
.dl{padding:10px 0;border-bottom:1px solid var(--line)}.dl a{color:var(--acc);font-weight:600}.dl code{color:var(--mut);font-size:13px;overflow-wrap:anywhere}
.tabs{display:flex;gap:8px;margin:16px 0 8px}pre{margin:0;background:var(--card);border:1px solid var(--line);border-radius:10px;padding:14px;font:12.5px/1.6 ui-monospace,monospace;overflow:auto;height:300px;overscroll-behavior:contain}
button{font:inherit;background:var(--card);color:var(--ink);border:1px solid var(--line);border-radius:8px;padding:8px 14px;min-height:44px;cursor:pointer}button[aria-pressed=true]{border-color:var(--acc);color:var(--acc);font-weight:600}button:focus-visible,a:focus-visible,pre:focus-visible{outline:3px solid var(--acc);outline-offset:2px}
.bad{color:var(--bad)!important}@media(prefers-reduced-motion:reduce){.bar i{transition:none}}
</style><main><h1>everpal builds</h1><p class="sub" id="sub" role="status">Connecting to the build server</p>
<div class="facts"><span id="facts"></span><button id="ask">Notify me when one finishes</button></div><div id="jobs"></div>
<section><h2>Earlier uploads</h2><div id="old"></div></section></main>
<script>
const $=i=>document.getElementById(i),S=["Waiting","Build","Checks","Upload"],T=[["build","Build output"],["checks","Checks"],["upload","Upload output"]],told={},ui=[];
const el=(t,c,x)=>{const e=document.createElement(t);if(c)e.className=c;if(x!==undefined)e.textContent=x;return e},mb=n=>(n/1e6).toFixed(0)+" MB";
$("ask").onclick=async()=>{if(!("Notification"in window))return;const p=await Notification.requestPermission();$("ask").textContent=p==="granted"?"You will be notified. Keep this tab open.":"Notifications are blocked in this browser"};
function dl(l){const d=el("div","dl"),p=el("p","",l.file),a=el("a","",l.url),c=el("code","","MD5 "+l.md5);if(l.url.startsWith("https://gofile.io/"))a.href=l.url;a.target="_blank";a.rel="noopener";const q=el("p");q.append(a);d.append(p,q,c);return d}
function make(j){const u={tab:"build"},s=el("section"),t=el("div","top");u.pct=el("div","big");t.append(el("h2","",j.name),u.pct);u.now=el("p","now");const b=el("div","bar");u.bar=el("i");b.append(u.bar);u.steps=el("ol");u.ups=el("div");u.dls=el("div");
 const tabs=el("div","tabs");u.btn=T.map(([k,n])=>{const x=el("button","",n);x.onclick=()=>{u.tab=k;u.end=true;draw(u)};tabs.append(x);return[k,x]});u.log=el("pre");u.log.tabIndex=0;u.end=true;
 s.append(t,u.now,b,u.steps,u.ups,u.dls,tabs,u.log);$("jobs").append(s);return u}
function draw(u){const at=u.end||u.log.scrollHeight-u.log.scrollTop-u.log.clientHeight<40;u.btn.forEach(([k,x])=>x.setAttribute("aria-pressed",k===u.tab));const n=u.out[u.tab].join("\n")||"Nothing yet";if(u.log.textContent!==n)u.log.textContent=n;if(at)u.log.scrollTop=u.log.scrollHeight;u.end=false}
function job(j,i){const u=ui[i]||(ui[i]=make(j)),p=j.p&&j.p.total>=100?j.p:null,done=j.step===4&&!j.failed,bad=j.failed;let sum=0,all=0;j.up.forEach(x=>{sum+=x.pos;all+=x.size});
 const pc=done?100:j.step===3?(all?Math.floor(sum*100/all):null):j.step===1&&p?p.pct:null;
 u.pct.textContent=bad?"Stopped":done?"Done":j.step===0?"Waiting":j.step===2?"Checking":pc===null?"…":pc+"%";u.pct.className="big"+(bad?" bad":"");
 u.bar.style.width=(pc===null?(j.step>1?100:0):pc)+"%";
 u.now.textContent=bad||(done?"Built, checked and uploaded.":j.step===0?"Starts when the build before it finishes.":j.step===1?(j.stage?"Preparing and checking the security rules first":"Building the ROM")+(p?": "+p.done.toLocaleString()+" of "+p.total.toLocaleString()+" steps"+(p.left?", about "+p.left+" left for this part":""):""):j.step===2?"Checking the finished ROM.":"Uploading to GoFile.");u.now.className="now"+(bad?" bad":"");
 u.steps.replaceChildren(...S.slice(1).map((t,k)=>el("li",done||k+1<j.step?"ok":k+1===j.step?"on":"",(done||k+1<j.step?"✓ ":"")+t)));
 u.ups.replaceChildren(...(j.step===3?j.up:[]).map(x=>{const d=el("div","up"),b=el("div","bar"),n=el("i"),q=Math.floor(x.pos*100/x.size);n.style.width=q+"%";b.append(n);d.append(el("p","",x.file+" – "+q+"% ("+mb(x.pos)+" of "+mb(x.size)+")"),b);return d}));
 const key=JSON.stringify(j.links);if(u.key!==key){u.key=key;u.dls.replaceChildren(...j.links.map(dl))}
 u.out=j.out;draw(u);
 if((done||bad)&&told[i]===false&&"Notification"in window&&Notification.permission==="granted")new Notification(j.name+(bad?" stopped":" is ready"));told[i]=!!(done||bad)}
let oldKey;
function show(d){if(!d.jobs){$("sub").textContent=d.error;return}
 $("sub").textContent=d.error||"Updated "+new Date(d.now*1000).toLocaleTimeString();$("sub").className="sub"+(d.error?" bad":"");
 $("facts").replaceChildren("CPU load ",el("b","",d.load.toFixed(0)+" on "+d.cpus+" cores"),"   Disk free ",el("b","",d.free+" GB"));$("facts").style.whiteSpace="pre-wrap";
 d.jobs.forEach(job);const k=JSON.stringify(d.earlier);if(k!==oldKey){oldKey=k;$("old").replaceChildren(...d.earlier.flatMap(e=>e.links.map(dl)))}
 const a=d.jobs.find(j=>j.step>0&&j.step<4&&!j.failed);document.title=(a?(a.step===1&&a.p&&a.p.total>=100?a.p.pct+"%":S[a.step])+" · "+a.name:"All done")+" · everpal builds"}
async function tick(){try{show(await(await fetch("status")).json())}catch(e){$("sub").textContent="This page lost its connection to the PC";$("sub").className="sub bad"}setTimeout(tick,6000)}tick();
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
