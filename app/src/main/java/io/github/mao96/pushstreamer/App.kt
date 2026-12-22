package io.github.mao96.pushstreamer

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import io.github.mao96.streamcore.service.StreamService

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        io.github.mao96.streamcore.diag.EventLog.init(this)
        StreamService.contentIntentFactory = { ctx ->
            PendingIntent.getActivity(
                ctx, 0,
                Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            )
        }
        StreamService.recordingStoreFactory = { ctx -> MediaSaver.store(ctx.applicationContext) }
        StreamService.liveListener = { ctx, _ -> StreamTileService.requestRefresh(ctx); StreamWidget.refresh(ctx) }
    }
}
