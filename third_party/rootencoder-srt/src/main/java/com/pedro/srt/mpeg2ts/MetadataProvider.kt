/*
 * NexTAK ICU addition to RootEncoder's MPEG-TS module (Apache License 2.0).
 */
package com.pedro.srt.mpeg2ts

/**
 * Supplies the latest KLV packet (e.g. a MISB ST 0601 local set) to send beside the video, or
 * null when there is nothing current to send. Called from the sender's thread about once a second.
 */
fun interface MetadataProvider {
  fun metadata(): ByteArray?
}
