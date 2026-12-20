"""Optionally transfer large build outputs via the GitHub text-only file API.
Only unsigned builds, dependency tools or synthetic screenshots may be staged.
No ref is created and there are no secrets on this machine.
"""
import base64, hashlib, json, os, subprocess, sys, time, zipfile
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor

repo = os.environ["GITHUB_REPOSITORY"]
def stage(block):
    body = json.dumps(dict(content=base64.b64encode(block).decode("ascii"), encoding="utf-8")).encode()
    for pause in (0, 7, 62):
        time.sleep(pause)
        response=subprocess.run(["gh","api","-X","POST",f"repos/{repo}/git/blobs","--input","-"],input=body,stdout=subprocess.PIPE)
        if response.returncode==0:
            return json.loads(response.stdout)["sha"]
    response.check_returncode()

for filename in sys.argv[1:]:
    path=Path(filename)
    assert path.name in ("apksig.jar","unsigned.zip","home.png","scan.png","view.png","sample.ply")
    raw=path.read_bytes()
    size=480*1024
    with ThreadPoolExecutor(max_workers=2) as pool:
        ids=list(pool.map(stage,(raw[i:i+size] for i in range(0,len(raw),size))))
    print("Transfer manifest "+json.dumps(dict(name=path.name,size=len(raw),sha256=hashlib.sha256(raw).hexdigest(),blobs=ids)),flush=True)
