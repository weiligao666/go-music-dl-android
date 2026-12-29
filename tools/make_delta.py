"""Build a verified GMDIFF01 update for one pair of signed APKs."""

import argparse
import hashlib
import io
from pathlib import Path
import struct
import zlib


MAX_APK_SIZE = 128 * 1024 * 1024
MAX_OPS = 65_536
BLOCK = 64
HEADER = struct.Struct(">8s32s32sI")
MAGIC = b"GMDIFF01"


def read_apk(path: Path) -> bytes:
    with path.open("rb") as source:
        data = source.read(MAX_APK_SIZE + 1)
    if len(data) > MAX_APK_SIZE:
        raise ValueError(f"APK exceeds 128 MiB: {path}")
    return data


def encode(base: bytes, target: bytes, header: bytes) -> bytes:
    # Index aligned base blocks, but probe every target byte to survive shifts.
    index = {}
    for offset in range(0, len(base) - BLOCK + 1, BLOCK):
        index.setdefault(base[offset:offset + BLOCK], offset)

    data = bytearray(header)
    start = pos = ops = 0
    # Reserve room for a literal, a copy and, if needed, a final literal.
    while pos + BLOCK <= len(target) and ops < MAX_OPS - 2:
        offset = index.get(target[pos:pos + BLOCK])
        if offset is None:
            pos += 1
            continue

        end = pos + BLOCK
        while pos > start and offset and target[pos - 1] == base[offset - 1]:
            pos -= 1
            offset -= 1
        if pos > start:
            data.extend(struct.pack(">BI", 1, pos - start))
            data.extend(target[start:pos])
            ops += 1

        # Extend long runs in chunks before finding their exact boundary.
        source = offset + end - pos
        limit = min(len(target), end + len(base) - source)
        while end + 4096 <= limit and target[end:end + 4096] == base[source:source + 4096]:
            end += 4096
            source += 4096
        while end < limit and target[end] == base[source]:
            end += 1
            source += 1
        data.extend(struct.pack(">BII", 0, offset, end - pos))
        ops += 1
        pos = start = end

    if start < len(target):
        data.extend(struct.pack(">BI", 1, len(target) - start))
        data.extend(target[start:])
    return zlib.compress(data, level=9)


def verify(patch: bytes, base: bytes, target: bytes) -> None:
    stream = io.BytesIO(zlib.decompress(patch))
    header = HEADER.unpack(stream.read(HEADER.size))
    if header != (MAGIC, hashlib.sha256(base).digest(), hashlib.sha256(target).digest(), len(target)):
        raise ValueError("incorrect patch header")

    restored = bytearray()
    ops = 0
    while opcode := stream.read(1):
        ops += 1
        if opcode == b"\x00":
            offset, length = struct.unpack(">II", stream.read(8))
            chunk = base[offset:offset + length]
        elif opcode == b"\x01":
            length, = struct.unpack(">I", stream.read(4))
            chunk = stream.read(length)
        else:
            raise ValueError("unknown patch opcode")
        if ops > MAX_OPS or not length or len(chunk) != length or len(restored) + length > len(target):
            raise ValueError("invalid patch operation")
        restored.extend(chunk)
    if restored != target:
        raise ValueError("patch did not reproduce the target APK")


def make_delta(base_path: Path, target_path: Path, output_dir: Path) -> Path | None:
    base = read_apk(base_path)
    target = read_apk(target_path)
    base_hash = hashlib.sha256(base).digest()
    target_hash = hashlib.sha256(target).digest()
    output = output_dir / f"go-music-android-from-{base_hash.hex()}.gmpatch"
    if output.resolve() in (base_path.resolve(), target_path.resolve()):
        raise ValueError("patch path overlaps an input APK")
    if base_hash != target_hash:
        patch = encode(base, target, HEADER.pack(MAGIC, base_hash, target_hash, len(target)))
        if len(patch) * 10 <= len(target) * 9:
            verify(patch, base, target)
            output_dir.mkdir(parents=True, exist_ok=True)
            output.write_bytes(patch)
            return output
    output.unlink(missing_ok=True)
    return None


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("BASE_APK", type=Path)
    parser.add_argument("TARGET_APK", type=Path)
    parser.add_argument("OUTPUT_DIR", type=Path)
    args = parser.parse_args()
    try:
        output = make_delta(args.BASE_APK, args.TARGET_APK, args.OUTPUT_DIR)
    except (OSError, ValueError) as exc:
        parser.error(str(exc))
    print(output if output else "Skipped: APKs are identical or savings are below 10%.")


if __name__ == "__main__":
    main()
