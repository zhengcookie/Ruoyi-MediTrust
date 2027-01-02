#!/usr/bin/env python3
"""Prepare a local, page-tagged evaluation corpus for issue #153 from the authorized PDF.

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


def sha256_hex(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest().upper()


def extract_tagged_paragraphs(pdf_path: Path) -> tuple[list[str], int]:
    import fitz  # PyMuPDF, local file processing only

    document = fitz.open(pdf_path)
    paragraphs: list[str] = []
    try:
        page_count = document.page_count
        for page_index in range(page_count):
            raw = document.load_page(page_index).get_text("text")
            raw = raw.replace("\r\n", "\n").replace("\r", "\n")
            for paragraph in re.split(r"\n\s*\n", raw.strip()):
                paragraph = paragraph.strip()
                if paragraph:
                    paragraphs.append(f"[PDF 第{page_index + 1}页]\n{paragraph}")
    finally:
        document.close()
    return paragraphs, page_count


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--pdf", required=True, help="Local path to the authorized guideline PDF")
    parser.add_argument("--out", required=True, help="Output corpus path outside the repository")
    args = parser.parse_args(argv)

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

    paragraphs, pages = extract_tagged_paragraphs(pdf_path)
    if not paragraphs:
        print("No text extracted from PDF", file=sys.stderr)
        return 4
    corpus = "\n\n".join(paragraphs)
    if len(corpus) > 100000:
        print(f"Corpus is {len(corpus)} characters; GuidelineService accepts at most 100000", file=sys.stderr)
        return 5
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(corpus, encoding="utf-8")
    print(f"pages={pages} paragraphs={len(paragraphs)} chars={len(corpus)} sha256={EXPECTED_SHA256}")
    print(f"corpus={out_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
