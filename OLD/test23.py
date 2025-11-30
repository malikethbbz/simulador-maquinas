import json
import threading
from time import time
from typing import Dict, List, Any

def load_lines(path: str) -> List[str]:
    try:
        with open(path, "r", encoding="utf-8") as f:
            return [l.strip() for l in f.readlines() if l.strip()]
    except:
        return []

def parse_kv_alpha(s: str) -> Dict[str, int]:
    out: Dict[str, int] = {}
    if not s:
        return out
    for pair in s.split(","):
        if ":" in pair:
            k, v = pair.split(":", 1)
            if k.isalpha() and v.isdigit():
                out[k] = int(v)
    return out

def parse_kv_num(s: str) -> Dict[int, int]:
    out: Dict[int, int] = {}
    if not s:
        return out
    for pair in s.split(","):
        if ":" in pair:
            k, v = pair.split(":", 1)
            if k.isdigit() and v.isdigit():
                out[int(k)] = int(v)
    return out

def default_machine(mid: str) -> Dict[str, Any]:
    return {
        "id": mid,
        "inventario": {"A": 10, "B": 10, "C": 10},
        "precios": {"A": 10, "B": 15, "C": 20},
        "efectivo": {50: 5, 20: 5, 10: 5, 5: 10, 1: 20},
        "reorden": {"A": 2, "B": 2, "C": 2},
        "denom_umbral": {50: 1, 20: 1, 10: 1, 5: 2, 1: 5},
        "capacidad": {50: 100, 20: 100, 10: 100, 5: 200, 1: 500},
        "ganancias": 0,
        "log": []
    }

def parse_machine(line: str) -> Dict[str, Any]:
    parts = line.split()
    mid = parts[0]
    kvs = dict(p.split("=") for p in parts[1:] if "=" in p)
    m = default_machine(mid)
    if "inv" in kvs: m["inventario"] = parse_kv_alpha(kvs["inv"])
    if "precios" in kvs: m["precios"] = parse_kv_alpha(kvs["precios"])
    if "ef" in kvs: m["efectivo"] = parse_kv_num(kvs["ef"])
    if "reorden" in kvs: m["reorden"] = parse_kv_alpha(kvs["reorden"])
    if "denomumbral" in kvs: m["denom_umbral"] = parse_kv_num(kvs["denomumbral"])
    if "capdenom" in kvs: m["capacidad"] = parse_kv_num(kvs["capdenom"])
    return m

def load_machines(path: str) -> Dict[str, Dict[str, Any]]:
    lines = load_lines(path)
    if not lines:
        return {f"m{i}": default_machine(f"m{i}") for i in range(1, 21)}
    out: Dict[str, Dict[str, Any]] = {}
    for ln in lines:
        m = parse_machine(ln)
        out[m["id"]] = m
    return out

def parse_pago(s: str) -> List[int] | None:
    if "[" not in s:
        return None
    inside = s[s.find("[")+1:s.find("]")]
    return [int(x) for x in inside.split() if x.isdigit()]

def parse_tx(line: str) -> Dict[str, Any]:
    parts = line.split()
    mid = parts[0]
    t = parts[1]
    if t == "venta":
        prod = parts[2]
        rest = " ".join(parts[3:])
        pago = parse_pago(rest)
        nums = [int(x) for x in rest.split() if x.isdigit()]
        monto = nums[0] if (nums and not pago) else None
        return {"tipo": "venta", "maquina": mid, "producto": prod, "pago": pago, "monto": monto}
    if t == "reponer":
        return {"tipo": "reponer", "maquina": mid, "producto": parts[2], "cantidad": int(parts[3])}
    if t == "retirar":
        return {"tipo": "retirar", "maquina": mid, "monto": int(parts[2])}
    return {"tipo": "error", "linea": line}

def load_txs(path: str) -> List[Dict[str, Any]]:
    return [parse_tx(l) for l in load_lines(path)]

def add_pago(ef: Dict[int, int], pago: List[int]) -> Dict[int, int] | None:
    if any(d not in ef for d in pago):
        return None
    for d in pago:
        ef[d] += 1
    return ef

def restar(ef: Dict[int, int], cambios: Dict[int, int]) -> Dict[int, int]:
    for d, q in cambios.items():
        ef[d] -= q
    return ef

def calc_cambio(v: int, ef: Dict[int, int]) -> Dict[int, int] | None:
    ds = sorted(ef.keys(), reverse=True)
    out: Dict[int, int] = {}
    r = v
    for d in ds:
        if r <= 0:
            break
        can = min(r // d, ef[d])
        if can > 0:
            out[d] = can
            r -= can * d
    return out if r == 0 else None

def venta(st: Dict[str, Any], tx: Dict[str, Any]) -> Dict[str, Any]:
    p = tx["producto"]
    if p not in st["precios"]:
        return st
    if st["inventario"].get(p, 0) <= 0:
        return st
    price = st["precios"][p]
    pago = tx["pago"]
    total = sum(pago) if pago else tx["monto"]
    if total < price:
        return st
    ef = st["efectivo"].copy()
    if pago:
        ef = add_pago(ef, pago)
        if ef is None:
            return st
    change_val = total - price
    cambio = calc_cambio(change_val, ef) if change_val > 0 else {}
    if change_val > 0 and cambio is None:
        return st
    if cambio:
        ef = restar(ef, cambio)
    st2 = st.copy()
    st2["inventario"] = st2["inventario"].copy()
    st2["inventario"][p] -= 1
    st2["efectivo"] = ef
    st2["ganancias"] += price
    st2["log"] = st["log"] + [f"[VENTA] {p}"]
    return st2

def reponer(st: Dict[str, Any], tx: Dict[str, Any]) -> Dict[str, Any]:
    p = tx["producto"]
    st2 = st.copy()
    st2["inventario"] = st2["inventario"].copy()
    st2["inventario"][p] = st2["inventario"].get(p, 0) + tx["cantidad"]
    st2["log"] = st["log"] + [f"[REPONER] {p} +{tx['cantidad']}"]
    return st2

def retirar(st: Dict[str, Any], tx: Dict[str, Any]) -> Dict[str, Any]:
    m = tx["monto"]
    cambio = calc_cambio(m, st["efectivo"])
    if not cambio:
        return st
    st2 = st.copy()
    st2["efectivo"] = restar(st["efectivo"].copy(), cambio)
    st2["log"] = st["log"] + [f"[RETIRAR] {m}"]
    return st2

def apply_tx(st: Dict[str, Any], tx: Dict[str, Any]) -> Dict[str, Any]:
    t = tx["tipo"]
    if t == "venta": return venta(st, tx)
    if t == "reponer": return reponer(st, tx)
    if t == "retirar": return retirar(st, tx)
    return st

def worker(mid: str, st: Dict[str, Any], txs: List[Dict[str, Any]], out: Dict[str, Dict[str, Any]]):
    cur = st
    for tx in txs:
        cur = apply_tx(cur, tx)
    out[mid] = cur

def run_sim(cfg: str, txt: str, outpath: str) -> Dict[str, Any]:
    machines = load_machines(cfg)
    txs = load_txs(txt)
    group: Dict[str, List[Dict[str, Any]]] = {}
    for tx in txs:
        group.setdefault(tx["maquina"], []).append(tx)
    res: Dict[str, Dict[str, Any]] = {}
    threads = []
    t0 = time()
    for mid, st in machines.items():
        tlist = group.get(mid, [])
        th = threading.Thread(target=worker, args=(mid, st, tlist, res))
        threads.append(th)
        th.start()
    for th in threads:
        th.join()
    t1 = time()
    rep = {"ms": (t1 - t0) * 1000, "estados": res}
    with open(outpath, "w", encoding="utf-8") as f:
        f.write(json.dumps(rep, indent=2))
    return rep

if __name__ == "__main__":
    rep = run_sim("maquinas.txt", "transacciones.txt", "reporte.json")
    print(json.dumps(rep, indent=2))
