package com.crease.scorer

import android.app.Application
import androidx.room.Room
import com.crease.scorer.data.AppDatabase
import com.crease.scorer.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Holds the single repository. The app is small enough not to need a DI framework. */
class CreaseApp : Application() {
    lateinit var repository: Repository
        private set

    override fun onCreate() {
        super.onCreate()
        val db = Room.databaseBuilder(this, AppDatabase::class.java, "crease.db").build()
        repository = Repository(db) { assets.open("seed.json").bufferedReader().use { it.readText() } }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { repository.seedIfEmpty() }
    }
}
