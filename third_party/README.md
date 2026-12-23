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

`rtsp-client` is the RTSP client and RTP parsers of
[rtsp-client-android](https://github.com/alexeyvasilyev/rtsp-client-android) 5.4.0 (Apache License
2.0, Copyright Alexey Vasilyev), from the 5.4.0 tag. The decoders and views are left out, which
also drops ExoPlayer, CameraX and jcodec from the app. The root build substitutes it for the JitPack
artifact. Changes, marked `// NexTAK ICU:`:

- `AacParser` returns every AAC frame of an RTP packet (RFC 3640 multi-AU), taken from upstream
  master. 5.4.0 returned empty frames for such packets, which made SRT servers drop relays of
  cameras with AAC audio every few seconds. Upstream releases with the fix require compileSdk 37.
- `AudioParser` / `G711Parser` / `RtspClient` use the list API for that.
- `RtpHeaderParser.readHeader` throws at end of stream. 5.4.0 returned null there and the read
  loop spun forever at full CPU when a camera closed the connection, so the relay never noticed.
