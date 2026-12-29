"""Package the existing macOS PNG representations unchanged in an ICNS container."""
from pathlib import Path
import struct
import sys

source = Path(__file__).resolve().parents[1] / "RivuletMac/Assets.xcassets/AppIcon.appiconset"
icons = [(16, "icp4", "ic11"), (32, "icp5", "ic12"), (128, "ic07", "ic13"),
         (256, "ic08", "ic14"), (512, "ic09", "ic10")]

def chunk(tag, data):
    return struct.pack(">4sI", tag.encode("ascii"), len(data)+8) + data

parts = []
for points, normal, retina in icons:
    for scale, tag in enumerate((normal, retina), 1):
        png = (source / f"icon_{points}x{points}@{scale}x.png").read_bytes()
        if png[:8] != b"\x89PNG\r\n\x1a\n" or struct.unpack_from(">II", png, 16) != (points*scale,)*2:
            raise ValueError(f"Unexpected icon for {points}pt at {scale}x")
        parts.append(chunk(tag, png))

Path(sys.argv[1]).write_bytes(chunk("icns", b"".join(parts)))
