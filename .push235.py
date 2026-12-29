import subprocess,json,hashlib,os,base64,pathlib
GH=["python3",os.path.expanduser("~/workspace/custom-connectors/custom.github-pat/bin/gh.py")]
ROOT=pathlib.Path.home()/"workspace/music-fusion"
def call(m,p,body=None):
    args=GH+[m,p]
    if body is not None:
        pathlib.Path("/tmp/body.json").write_text(json.dumps(body))
        args.append("/tmp/body.json")
    out=subprocess.check_output(args,text=True)
    st,rest=out.split("\n",1); assert st.startswith("2"),(m,p,st,rest[:500])
    return json.loads(rest) if rest.strip() else {}
head=call("GET","/repos/shanmuxin86/WuYinBuQuan/git/ref/heads/main")["object"]["sha"]
print("head",head,flush=True)
commit=call("GET",f"/repos/shanmuxin86/WuYinBuQuan/git/commits/{head}")
tree_sha=commit["tree"]["sha"]
tree=call("GET",f"/repos/shanmuxin86/WuYinBuQuan/git/trees/{tree_sha}?recursive=1")
remote={e["path"]:e["sha"] for e in tree["tree"] if e["type"]=="blob"}
excl=lambda p: p=="render.yaml" or "instabox" in p or p.startswith("docs/previews/") or "PULL_REQUEST_TEMPLATE" in p or p.startswith(".git/")
changed=[];local=set()
for fp in ROOT.rglob("*"):
    if not fp.is_file(): continue
    rel=str(fp.relative_to(ROOT))
    if excl(rel): continue
    local.add(rel);data=fp.read_bytes()
    sha=hashlib.sha1(b"blob "+str(len(data)).encode()+b"\0"+data).hexdigest()
    if remote.get(rel)!=sha: changed.append((rel,data))
missing=[p for p in remote if p not in local and not excl(p)]
print("changed",len(changed),"missing_local",missing[:10],flush=True)
entries=[]
for rel,data in changed:
    try: content=data.decode()
    except: content=None
    if content is not None:
        blob=call("POST","/repos/shanmuxin86/WuYinBuQuan/git/blobs",{"content":content,"encoding":"utf-8"})
    else:
        blob=call("POST","/repos/shanmuxin86/WuYinBuQuan/git/blobs",{"content":base64.b64encode(data).decode(),"encoding":"base64"})
    entries.append({"path":rel,"mode":"100644","type":"blob","sha":blob["sha"]})
newtree=call("POST","/repos/shanmuxin86/WuYinBuQuan/git/trees",{"base_tree":tree_sha,"tree":entries})
nc=call("POST","/repos/shanmuxin86/WuYinBuQuan/git/commits",{"message":"fix235 v0.5.55: MV桌面歌词根因修复(exitMv清mvDirect后恢复)","tree":newtree["sha"],"parents":[head]})
call("PATCH","/repos/shanmuxin86/WuYinBuQuan/git/refs/heads/main",{"sha":nc["sha"]})
print("pushed",nc["sha"],"files",len(entries))
