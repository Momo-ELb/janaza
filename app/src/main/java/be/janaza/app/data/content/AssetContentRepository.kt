package be.janaza.app.data.content

import android.content.Context
import be.janaza.app.di.IoDispatcher
import be.janaza.app.domain.model.ContactDirectory
import be.janaza.app.domain.model.GuideContent
import be.janaza.app.domain.repository.ContentRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AssetContentRepository
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        @param:IoDispatcher private val io: CoroutineDispatcher,
    ) : ContentRepository {
        private val lock = Mutex()
        private var guide: GuideContent? = null
        private var contacts: ContactDirectory? = null

        override suspend fun guide(): GuideContent =
            lock.withLock {
                guide ?: ContentParser.parseGuide(read("guide.json")).also { guide = it }
            }

        override suspend fun contacts(): ContactDirectory =
            lock.withLock {
                contacts ?: ContentParser.parseContacts(read("contacts.json")).also { contacts = it }
            }

        private suspend fun read(file: String): String =
            withContext(io) {
                context.assets
                    .open("content/$file")
                    .bufferedReader()
                    .use { it.readText() }
            }
    }
