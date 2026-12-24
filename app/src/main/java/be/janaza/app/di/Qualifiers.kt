package be.janaza.app.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

/** Réponses, étapes cochées, documents et prénoms. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class JourneyStore

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SettingsStore
