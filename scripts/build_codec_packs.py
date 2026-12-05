#!/usr/bin/env python3
"""Deterministic codec extension pack builder for SonyPhotoTransfer.

Extracts verified prebuilt native `.so` libraries from upstream Maven/JitPack AARs,
checks 16 KB ELF page alignment on 64-bit ABIs, packages per-ABI deterministic ZIPs,
and generates `manifest.json` + `SHA256SUMS.txt` + Kotlin catalog constants.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import struct
import sys
import urllib.request
import zipfile
from dataclasses import dataclass
from pathlib import Path
from typing import Dict, List

DEFAULT_MPV_AAR_URL = (
    "https://repo1.maven.org/maven2/dev/jdtech/mpv/libmpv/1.1.0/libmpv-1.1.0.aar"
)
DEFAULT_LIBRAW_AAR_URL = (
    "https://jitpack.io/com/github/dburckh/AndroidLibRaw/2.0.7/AndroidLibRaw-2.0.7.aar"
)

SUPPORTED_ABIS = ["arm64-v8a", "armeabi-v7a", "x86_64", "x86"]
ABI_64BIT = {"arm64-v8a", "x86_64"}
FIXED_ZIP_DATE_TIME = (1980, 1, 1, 0, 0, 0)
MIN_PAGE_ALIGN_64BIT = 0x4000  # 16 KB for Android 15+


@dataclass(frozen=True)
class PackDefinition:
    pack_id: str
    version: str
    source_key: str  # "mpv" or "libraw"
    zip_prefix: str
    ordered_libraries: List[str]


PACKS = [
    PackDefinition(
        pack_id="video_mpv",
        version="1.1.0",
        source_key="mpv",
        zip_prefix="sonytransfer-video-mpv-1.1.0",
        ordered_libraries=[
            "libc++_shared.so",
            "libavutil.so",
            "libswresample.so",
            "libswscale.so",
            "libavcodec.so",
            "libavformat.so",
            "libavfilter.so",
            "libavdevice.so",
            "libmpv.so",
            "libplayer.so",
        ],
    ),
    PackDefinition(
        pack_id="raw_libraw",
        version="2.0.7",
        source_key="libraw",
        zip_prefix="sonytransfer-raw-libraw-2.0.7",
        ordered_libraries=[
            "libraw.so",
            "libandroidraw.so",
        ],
    ),
]


def download_if_needed(url: str, dest: Path) -> Path:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.stat().st_size > 0:
        return dest
    print(f"Downloading {url} -> {dest}")
    req = urllib.request.Request(url, headers={"User-Agent": "SonyPhotoTransfer-Packager"})
    with urllib.request.urlopen(req, timeout=120) as resp, open(dest, "wb") as out:
        while True:
            chunk = resp.read(65536)
            if not chunk:
                break
            out.write(chunk)
    return dest


def check_elf64_16kb_alignment(elf_bytes: bytes, label: str) -> None:
    if len(elf_bytes) < 64 or elf_bytes[:4] != b"\x7fELF":
        raise ValueError(f"{label} is not a valid ELF binary")
    ei_class = elf_bytes[4]
    if ei_class != 2:
        raise ValueError(f"{label} expected ELF64 class=2, got {ei_class}")
    e_phoff = struct.unpack_from("<Q", elf_bytes, 32)[0]
    e_phentsize, e_phnum = struct.unpack_from("<HH", elf_bytes, 54)
    load_aligns: List[int] = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        p_type = struct.unpack_from("<I", elf_bytes, off)[0]
        if p_type == 1:  # PT_LOAD
            p_align = struct.unpack_from("<Q", elf_bytes, off + 48)[0]
            load_aligns.append(p_align)
    if not load_aligns:
        raise ValueError(f"{label} has no PT_LOAD segments")
    bad = [hex(a) for a in load_aligns if a < MIN_PAGE_ALIGN_64BIT]
    if bad:
        raise ValueError(
            f"{label} fails 16 KB page alignment (PT_LOAD p_align={bad}, need >= 0x4000)"
        )


def write_deterministic_zip(out_zip: Path, files_by_name: Dict[str, bytes]) -> int:
    total_extracted = 0
    tmp_zip = out_zip.with_suffix(".zip.tmp")
    with zipfile.ZipFile(
        tmp_zip, mode="w", compression=zipfile.ZIP_DEFLATED, compresslevel=6
    ) as zf:
        for name in sorted(files_by_name.keys()):
            payload = files_by_name[name]
            total_extracted += len(payload)
            info = zipfile.ZipInfo(filename=name, date_time=FIXED_ZIP_DATE_TIME)
            info.compress_type = zipfile.ZIP_DEFLATED
            info.create_system = 3  # Unix
            info.external_attr = (0o644 & 0xFFFF) << 16
            zf.writestr(info, payload, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
    if out_zip.exists():
        out_zip.unlink()
    tmp_zip.rename(out_zip)
    return total_extracted


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest().lower()


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Build deterministic codec extension packs from upstream AARs."
    )
    parser.add_argument("--mpv-aar", type=Path, default=None, help="Local path to libmpv AAR")
    parser.add_argument(
        "--libraw-aar", type=Path, default=None, help="Local path to AndroidLibRaw AAR"
    )
    parser.add_argument("--out", type=Path, default=Path("dist/codecs"), help="Output directory")
    parser.add_argument("--tag", type=str, default="codecs-v1", help="Release tag metadata")
    args = parser.parse_args()

    out_dir: Path = args.out
    out_dir.mkdir(parents=True, exist_ok=True)
    cache_dir = out_dir / "_aar_cache"

    mpv_aar = args.mpv_aar or download_if_needed(
        DEFAULT_MPV_AAR_URL, cache_dir / "libmpv-1.1.0.aar"
    )
    libraw_aar = args.libraw_aar or download_if_needed(
        DEFAULT_LIBRAW_AAR_URL, cache_dir / "AndroidLibRaw-2.0.7.aar"
    )

    aars = {"mpv": mpv_aar, "libraw": libraw_aar}
    for key, p in aars.items():
        if not p.exists():
            print(f"ERROR: Missing {key} AAR at {p}", file=sys.stderr)
            return 1

    manifest_packs: Dict[str, dict] = {}
    sha_lines: List[str] = []
    kotlin_snippets: List[str] = []

    with zipfile.ZipFile(mpv_aar, "r") as z_mpv, zipfile.ZipFile(libraw_aar, "r") as z_raw:
        zips = {"mpv": z_mpv, "libraw": z_raw}

        for pack in PACKS:
            src_zip = zips[pack.source_key]
            artifacts: Dict[str, dict] = {}
            kotlin_lines = [f"// {pack.pack_id} v{pack.version}"]

            for abi in SUPPORTED_ABIS:
                extracted_map: Dict[str, bytes] = {}
                for lib_name in pack.ordered_libraries:
                    entry = f"jni/{abi}/{lib_name}"
                    try:
                        raw_bytes = src_zip.read(entry)
                    except KeyError:
                        raise KeyError(f"Missing {entry} in {aars[pack.source_key]}")
                    if abi in ABI_64BIT:
                        check_elf64_16kb_alignment(raw_bytes, f"{pack.pack_id}:{abi}:{lib_name}")
                    extracted_map[lib_name] = raw_bytes

                zip_filename = f"{pack.zip_prefix}-{abi}.zip"
                zip_path = out_dir / zip_filename
                extracted_size = write_deterministic_zip(zip_path, extracted_map)
                zip_size = zip_path.stat().st_size
                zip_sha = sha256_file(zip_path)

                artifacts[abi] = {
                    "abi": abi,
                    "filename": zip_filename,
                    "zipSizeBytes": zip_size,
                    "extractedSizeBytes": extracted_size,
                    "zipSha256": zip_sha,
                }
                sha_lines.append(f"{zip_sha}  {zip_filename}")
                kotlin_lines.append(
                    f'"{abi}" to CodecArtifact(\n'
                    f'    abi = "{abi}",\n'
                    f'    filename = "{zip_filename}",\n'
                    f'    zipSizeBytes = {zip_size}L,\n'
                    f'    extractedSizeBytes = {extracted_size}L,\n'
                    f'    zipSha256 = "{zip_sha}"\n'
                    f"),"
                )
                print(
                    f"[OK] {pack.pack_id} {abi:12s} -> {zip_filename} "
                    f"({zip_size:,} B zip, {extracted_size:,} B raw, sha256={zip_sha[:12]}...)"
                )

            manifest_packs[pack.pack_id] = {
                "packId": pack.pack_id,
                "version": pack.version,
                "libraries": pack.ordered_libraries,
                "artifacts": artifacts,
            }
            kotlin_snippets.append("\n".join(kotlin_lines))

    manifest = {
        "schemaVersion": 1,
        "generatedTag": args.tag,
        "packs": manifest_packs,
    }
    (out_dir / "manifest.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out_dir / "SHA256SUMS.txt").write_text("\n".join(sha_lines) + "\n", encoding="utf-8")

    print("\n=== Kotlin CodecArtifact Entries (paste into CodecCatalog.kt) ===")
    for snippet in kotlin_snippets:
        print(snippet)
        print()

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
