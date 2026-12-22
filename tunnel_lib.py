"""Termux main InRelease 2026-12-22, VALIDSIG CC72CF8BA7DBFA0182877D045A897D96E57CF20C."""
import hashlib
import io
import tarfile
import urllib.request

def tunnel_libraries(deps):
    builds = [
        ("arm64-v8a", "aarch64", "80698b072b98ca2ac1d1ea32afea60274466df8f8e588ea428fe176d531849e1"),
        ("x86_64", "x86_64", "89aa338735022fd3154ae0b423898dd3ad30aa008bb980fe0cab2db990eeae85"),
    ]
    result = []
    for abi, arch, digest in builds:
        package = "cloudflared_2026.12.2_" + arch + ".deb"
        cache = deps / "cloudflared" / package
        if cache.exists():
            data = cache.read_bytes()
        else:
            url = "https://packages.termux.dev/apt/termux-main/pool/main/c/cloudflared/" + package
            with urllib.request.urlopen(url, timeout=60) as source:
                data = source.read(10_000_000)
        if hashlib.sha256(data).hexdigest() != digest:
            raise ValueError("Invalid tunnel dependency")
        if not cache.exists():
            cache.parent.mkdir(exist_ok=True)
            cache.write_bytes(data)
        start = data.index(b"\xfd7zXZ\x00",data.index(b"data.tar.xz"))
        with tarfile.open(fileobj=io.BytesIO(data[start:]), mode="r:xz") as ar:
            binary = ar.extractfile("./data/data/com.termux/files/usr/bin/cloudflared").read()
        result.append((abi + "/libpf_tunnel.so", binary))
    return result
