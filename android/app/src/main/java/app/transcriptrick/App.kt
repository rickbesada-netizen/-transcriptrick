package app.transcriptrick

import android.app.Application
import app.transcriptrick.data.Settings
import app.transcriptrick.data.Store
import app.transcriptrick.net.NewPipeDownloader
import app.transcriptrick.net.buildHttpClient
import app.transcriptrick.work.QueueWorker
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.Locale

class App : Application() {
    lateinit var http: OkHttpClient
        private set
    lateinit var store: Store
        private set
    lateinit var settings: Settings
        private set
    lateinit var updater: Updater
        private set

    override fun onCreate() {
        super.onCreate()
        http = buildHttpClient()
        store = Store(this)
        settings = Settings(this)
        updater = Updater(this, http)
        val locale = Locale.getDefault()
        NewPipe.init(
            NewPipeDownloader(http),
            Localization.fromLocale(locale),
            ContentCountry(locale.country.ifBlank { "US" }),
        )
        QueueWorker.createChannel(this)
        // Anything cut off when the app last closed goes back in line.
        store.requeueInterrupted()
        if (store.jobs.value.any { it.active }) QueueWorker.kick(this)
    }

    fun workKick() = QueueWorker.kick(this)
}
