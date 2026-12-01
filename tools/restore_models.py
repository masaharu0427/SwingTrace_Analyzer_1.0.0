import hashlib, json, pathlib, tempfile, os
root = pathlib.Path(__file__).resolve().parent.parent
manifest = json.loads((root / "model_parts/manifest.json").read_text())
for target, info in manifest.items():
    out = root / target
    out.parent.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256()
    total = 0
    with tempfile.NamedTemporaryFile(dir=out.parent, delete=False) as f:
        tmp = pathlib.Path(f.name)
        try:
            for part in info["parts"]:
                data = (root / part).read_bytes()
                digest.update(data)
                total += len(data)
                f.write(data)
            if total != info["size"] or digest.hexdigest() != info["sha256"]:
                raise RuntimeError("Model checksum mismatch: " + target)
            f.close()
            os.replace(tmp, out)
        finally:
            tmp.unlink(missing_ok=True)
    print("Restored:", target, total, "bytes")
