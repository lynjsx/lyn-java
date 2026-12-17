import json, time, urllib.request, concurrent.futures, sys
PORT = sys.argv[1] if len(sys.argv) > 1 else "9212"
URL = f"http://127.0.0.1:{PORT}/_lyn/rpc"
def rpc(body):
    req = urllib.request.Request(URL, data=json.dumps(body).encode(), headers={"X-Lyn-Rpc": "1", "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req) as r: return r.status, json.loads(r.read())
    except urllib.error.HTTPError as e: return e.code, json.loads(e.read() or b'{}')
def get(path):
    t = time.time()
    with urllib.request.urlopen(f"http://127.0.0.1:{PORT}{path}") as r: n = len(r.read())
    return time.time() - t, n
call = {"fn": "exprRpc", "args": ["(1+2)*3-4/5^2"]}
t = time.time(); codes = [rpc(call)[0] for _ in range(200)]; seq = time.time() - t
t = time.time()
with concurrent.futures.ThreadPoolExecutor(20) as ex: par = list(ex.map(lambda _: rpc(call)[0], range(200)))
part = time.time() - t
t = time.time(); bcodes = [rpc({"batch": [call] * 50}) for _ in range(4)]; bt = time.time() - t
print(f"200 sequential RPCs: {seq:.3f}s codes={set(codes)}")
print(f"200 RPCs, 20 threads: {part:.3f}s codes={sorted(set(par))} count429={par.count(429)}")
print(f"4 batches x 50: {bt:.3f}s codes={[c for c,_ in bcodes]} first={json.dumps(bcodes[0][1])[:160]}")
s, b = rpc({"batch": [call] * 51}); print("batch of 51:", s, json.dumps(b)[:150])
s, b = rpc({"batch": [call, {"fn": "nope", "args": []}, {"fn": "exprRpc", "args": ["1/0"]}, {"fn": "adminOnly", "args": []}]}); print("mixed batch:", s, json.dumps(b)[:500])
s, b = rpc({"batch": []}); print("empty batch:", s, json.dumps(b)[:150])
s, b = rpc({"batch": [{"batch": [call]}]}); print("nested batch:", s, json.dumps(b)[:200])
for path in ["/table/sort/name/asc/per/10000", "/table/q/a/sort/amount/desc/per/10000", "/render"]:
    ts = [get(path) for _ in range(5)]
    print(f"GET {path}: " + ", ".join(f"{a*1000:.0f}ms" for a, _ in ts) + f" ({ts[0][1]} bytes)")
for n in [10000, 30000]:
    csv = ("\"q,\"\"x\"\"\nline\",b,c\n") * n
    t = time.time(); s, b = rpc({"fn": "csvRpc", "args": [csv]}); print(f"csvRpc {len(csv)} chars ({n} rows): {s} {time.time()-t:.3f}s", json.dumps(b)[:80])
for terms in [1000, 10000, 50000]:
    e = "+".join(["(1*2-3/4)"] * terms)
    t = time.time(); s, b = rpc({"fn": "exprRpc", "args": [e]}); print(f"exprRpc {terms} terms ({len(e)} chars): {s} {time.time()-t:.3f}s value={b.get('result',{}).get('value')}")
for per in [100, 1000, 10000]:
    t = time.time(); s, b = rpc({"fn": "rowsRpc", "args": ["", "name", False, 1, per]}); print(f"rowsRpc per={per}: {s} {time.time()-t:.3f}s rows={len(b['result']['rows'])}")
