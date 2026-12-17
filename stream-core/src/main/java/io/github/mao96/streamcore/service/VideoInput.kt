package io.github.mao96.streamcore.service

/** Where the encoded picture comes from. Can be changed while live. */
enum class VideoInput {
    /** Phone camera (front/back, torch, zoom). */
    CAMERA,
    /** USB UVC device over OTG: webcams, thermal cameras, HDMI capture cards. */
    USB,
    /** Whole screen via MediaProjection (e.g. a drone app). Needs user consent each time. */
    SCREEN,
}
