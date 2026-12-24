package be.janaza.app.domain.usecase

import be.janaza.app.domain.model.PersonalGuide
import be.janaza.app.domain.repository.ContentRepository
import be.janaza.app.domain.repository.JourneyRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Guide de la famille, à jour après chaque case cochée. Null tant que les trois questions n'ont pas de réponse. */
class ObserveGuide
    @Inject
    constructor(
        private val content: ContentRepository,
        private val journeys: JourneyRepository,
        private val buildGuide: BuildGuide,
    ) {
        operator fun invoke(): Flow<PersonalGuide?> =
            flow {
                val guide = content.guide()
                val directory = content.contacts()
                emitAll(
                    journeys.journey.map { journey ->
                        journey.situation?.let { buildGuide(guide, directory, it, journey.progress) }
                    },
                )
            }
    }
