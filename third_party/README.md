# Vendored code

`rootencoder-srt` and `rootencoder-udp` are the `srt` and `udp` modules of
[RootEncoder](https://github.com/pedroSG94/RootEncoder) 2.8.2 (Apache License 2.0,
Copyright pedroSG94), taken from the published sources jar. The root build substitutes them
for the JitPack artifacts of the same version.

Changes, all marked `// NexTAK ICU:` in the code:

- `Codec.KLV`, a KLV data track declared in the PMT as stream type 0x06 with a `KLVA`
  registration descriptor (asynchronous KLV, MISB ST 1402).
- `KlvPacket` wraps one KLV packet in a private_stream_1 PES on its own PID, without PCR.
- `SrtClient` / `UdpClient` take a `MetadataProvider`; when it is set the sender adds the KLV
  track and sends the latest packet about once a second, next to the video.

When upgrading RootEncoder, re-apply these changes to the new sources or drop the modules if
upstream gains a metadata track.
