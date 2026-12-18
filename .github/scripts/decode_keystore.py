"""Decode the RELEASE_KEYSTORE_BASE64 secret into a keystore file.

Copy-paste through browsers and editors often adds noise: line breaks,
spaces, quotes, a leading "NAME=" or invisible Unicode characters. This
keeps only base64 characters, fixes padding and prints non-secret hints
(lengths and character counts) when decoding fails.
"""
import base64
import os
import re
import sys

raw = os.environ.get("KEYSTORE_B64", "")
out = sys.argv[1]

text = raw.strip().strip("'\"")
text = re.sub(r"^\s*RELEASE_KEYSTORE_BASE64\s*[:=]\s*", "", text)
non_ascii = sum(1 for c in text if ord(c) > 127)
kept = re.sub(r"[^A-Za-z0-9+/=_-]", "", text)
removed = len(text) - len(kept)
kept = kept.rstrip("=").replace("-", "+").replace("_", "/")
kept += "=" * (-len(kept) % 4)

print(f"secret length {len(raw)}, base64 characters kept {len(kept)}, "
      f"other characters removed {removed} (non-ASCII {non_ascii})")

try:
    data = base64.b64decode(kept, validate=True)
except Exception as e:  # noqa: BLE001
    print(f"::error::RELEASE_KEYSTORE_BASE64 is not valid base64 ({e}). "
          "Paste the whole content of RELEASE_KEYSTORE_BASE64.txt")
    sys.exit(1)

if len(data) < 1000:
    print(f"::error::RELEASE_KEYSTORE_BASE64 decodes to only {len(data)} bytes; "
          "a keystore is about 4 KB. Paste the whole content of RELEASE_KEYSTORE_BASE64.txt")
    sys.exit(1)

if data[:1] != b"\x30":
    print("::error::RELEASE_KEYSTORE_BASE64 does not decode to a PKCS#12 keystore. "
          "Paste the content of RELEASE_KEYSTORE_BASE64.txt, not another file")
    sys.exit(1)

# The outer DER SEQUENCE states the full length; a cut-off paste is shorter.
expected = None
if len(data) > 2 and data[1] & 0x80:
    n = data[1] & 0x7F
    expected = 2 + n + int.from_bytes(data[2:2 + n], "big")
elif len(data) > 1:
    expected = 2 + data[1]
if expected is not None and expected != len(data):
    print(f"::error::RELEASE_KEYSTORE_BASE64 decodes to {len(data)} bytes but the keystore "
          f"says it is {expected} bytes, so the paste was cut off or has extra text. "
          "Paste the whole content of RELEASE_KEYSTORE_BASE64.txt")
    sys.exit(1)

with open(out, "wb") as f:
    f.write(data)
print(f"keystore decoded: {len(data)} bytes")
