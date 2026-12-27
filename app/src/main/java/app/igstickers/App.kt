package app.igstickers

import android.app.Application
import app.igstickers.data.Account
import app.igstickers.data.Importer
import app.igstickers.data.ProjectStore
import app.igstickers.publish.Publishing
import java.io.File

class App : Application() {
    val store by lazy { ProjectStore(File(filesDir, "creaciones")) }
    val importer by lazy { Importer(this, store) }
    val account by lazy { Account(this) }
    val publishing by lazy { Publishing(this) }
}
