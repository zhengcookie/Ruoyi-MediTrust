#!/usr/bin/env python3
"""Prepare a local, window-sliced, page-tagged evaluation corpus for issue #153 from the authorized PDF.

Window slicing (~1300 chars, 450-char overlap, word-boundary break) keeps evidence passages
short enough for local bilingual lexical retrieval while preserving [PDF 第N页] trace tags.
The real guideline text MUST stay outside the repository. This script refuses to write
its output inside the repository and performs no network access.
"""
from __future__ import annotations

import argparse
import hashlib
import re
import sys
from pathlib import Path

EXPECTED_SHA256 = "B9759E0A65B8FAF2186A1637A800E4069DFB91D0A9D3AA1AC600FD94A60BC7F6"
REPO_ROOT = Path(__file__).resolve().parent.parent
LIGATURES = {"\ufb00": "ff", "\ufb01": "fi", "\ufb02": "fl", "\ufb03": "ffi", "\ufb04": "ffl"}


def sha256_hex(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest().upper()


def clean_page_text(raw: str) -> str:
    for src, dst in LIGATURES.items():
        raw = raw.replace(src, dst)
    raw = re.sub(r"-\s*\n\s*", "", raw)
    return re.sub(r"\s+", " ", raw).strip()


def slice_windows(page_tag: str, body: str, window_size: int, overlap: int) -> list[str]:
    text = f"{page_tag} {body}"
    n = len(text)
    start = 0
    windows: list[str] = []
    while start < n:
        end = min(n, start + window_size)
        if end < n:
            sp = text.rfind(" ", end - 100, end)
            if sp > start + window_size // 2:
                end = sp
        chunk = text[start:end]
        if not chunk.startswith("[PDF"):
            chunk = f"{page_tag} {chunk}"
        windows.append(chunk)
        if end >= n:
            break
        start = end - overlap
    return windows


def extract_tagged_paragraphs(pdf_path: Path, window_size: int, overlap: int) -> tuple[list[str], int]:
    import fitz  # PyMuPDF, local file processing only

    document = fitz.open(pdf_path)
    paragraphs: list[str] = []
    try:
        page_count = document.page_count
        for page_index in range(page_count):
            raw = document.load_page(page_index).get_text("text")
            raw = raw.replace("\r\n", "\n").replace("\r", "\n")
            body = clean_page_text(raw)
            if body:
                paragraphs.extend(slice_windows(f"[PDF 第{page_index + 1}页]", body, window_size, overlap))
    finally:
        document.close()
    return paragraphs, page_count


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdf", required=True, help="Local path to the authorized guideline PDF")
    parser.add_argument("--out", required=True, help="Output corpus path outside the repository")
    parser.add_argument("--window-size", type=int, default=1300)
    parser.add_argument("--overlap", type=int, default=450)
    args = parser.parse_args(argv)

    if args.window_size < 200 or args.overlap < 0 or args.overlap >= args.window_size // 2:
        print("Invalid --window-size / --overlap combination", file=sys.stderr)
        return 2

    pdf_path = Path(args.pdf).expanduser().resolve()
    out_path = Path(args.out).expanduser().resolve()
    if not pdf_path.is_file():
        print(f"PDF not found: {pdf_path}", file=sys.stderr)
        return 2
    try:
        out_path.relative_to(REPO_ROOT)
    except ValueError:
        pass
    else:
        print("Refusing to write real guideline text inside the repository: " + str(out_path), file=sys.stderr)
        return 2

    actual = sha256_hex(pdf_path)
    if actual != EXPECTED_SHA256:
        print(f"PDF SHA-256 mismatch: expected {EXPECTED_SHA256}, got {actual}", file=sys.stderr)
        return 3

    paragraphs, pages = extract_tagged_paragraphs(pdf_path, args.window_size, args.overlap)
    if not paragraphs:
        print("No text extracted from PDF", file=sys.stderr)
        return 4
    corpus = "\n\n".join(paragraphs)
    if len(corpus) > 100000:
        print(f"Corpus is {len(corpus)} characters; GuidelineService accepts at most 100000", file=sys.stderr)
        return 5
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(corpus, encoding="utf-8")
    print(f"pages={pages} paragraphs={len(paragraphs)} chars={len(corpus)} window={args.window_size} overlap={args.overlap} sha256={EXPECTED_SHA256}")
    print(f"corpus={out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
