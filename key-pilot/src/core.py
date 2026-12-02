"""Key logic: generate, validate, copy, remove. No UI code here."""
import hashlib
import os
import shutil
import subprocess

from config import MIN_BITS

def run(cmd):
    r = subprocess.run(cmd, capture_output=True, text=True)
    if r.returncode != 0:
        raise RuntimeError(r.stderr.strip() or "openssl failed")
    return r.stdout

def paths(cfg):
    d = os.path.expanduser(cfg["path"])
    return d, os.path.join(d, cfg["private"]), os.path.join(d, cfg["public"])

def generate(cfg):
    d, priv, pub = paths(cfg)
    bits = int(cfg["bits"])
    if bits < MIN_BITS:
        raise ValueError(f"bits must be >= {MIN_BITS}")
    os.makedirs(d, exist_ok=True)
    run(["openssl", "genpkey", "-algorithm", "RSA",
         "-pkeyopt", f"rsa_keygen_bits:{bits}", "-out", priv])
    os.chmod(priv, 0o600)
    run(["openssl", "rsa", "-pubout", "-in", priv, "-out", pub])
    return [f"Created {priv}", f"Created {pub}"]

def validate(cfg):
    _, priv, pub = paths(cfg)
    for f in (priv, pub):
        if not os.path.isfile(f):
            raise FileNotFoundError(f"Missing: {f}")
    m1 = run(["openssl", "rsa", "-in", priv, "-noout", "-modulus"])
    m2 = run(["openssl", "rsa", "-pubin", "-in", pub, "-noout", "-modulus"])
    h1 = hashlib.md5(m1.encode()).hexdigest()
    h2 = hashlib.md5(m2.encode()).hexdigest()
    ok = h1 == h2
    return ok, [f"private md5: {h1}", f"public  md5: {h2}",
                "VALID - keys match" if ok else "INVALID - keys do NOT match"]

def pick(cfg, which):
    _, priv, pub = paths(cfg)
    return {"both": [priv, pub], "private": [priv], "public": [pub]}[which]


def copy_keys(cfg, which, dest_dir):
    dest_dir = os.path.expanduser(dest_dir)
    os.makedirs(dest_dir, exist_ok=True)
    out = []
    for f in pick(cfg, which):
        if not os.path.isfile(f):
            out.append(f"Missing, skipped: {f}")
            continue
        t = os.path.join(dest_dir, os.path.basename(f))
        shutil.copy2(f, t)
        out.append(f"Copied {f} -> {t}")
    return out

def remove_keys(cfg, which):
    out = []
    for f in pick(cfg, which):
        if os.path.isfile(f):
            os.remove(f)
            out.append(f"Removed {f}")
        else:
            out.append(f"Not found: {f}")
    return out