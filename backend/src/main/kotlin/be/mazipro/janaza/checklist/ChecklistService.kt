package be.mazipro.janaza.checklist

import be.mazipro.janaza.api.NotFoundException
import be.mazipro.janaza.content.ContentKeysRepository
import be.mazipro.janaza.content.ContentProperties
import be.mazipro.janaza.content.Destination
import be.mazipro.janaza.content.Language
import be.mazipro.janaza.content.Region
import be.mazipro.janaza.content.rules.AnswerBuilder
import be.mazipro.janaza.content.rules.brusselsToday
import be.mazipro.janaza.content.rules.checklistView
import be.mazipro.janaza.content.view.ChecklistView
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** GET /api/v1/checklists/{region}/{destination} (A1, A2, A4 to A6, N10, N11): loads the rows, the rules do the rest. */
@Service
class ChecklistService(
    private val repository: ChecklistRepository,
    private val keys: ContentKeysRepository,
    private val properties: ContentProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun checklist(
        region: Region,
        destination: Destination,
        lang: Language,
    ): ChecklistView {
        val answer = AnswerBuilder(lang, brusselsToday(clock), keys.activeKeys())
        val view =
            checklistView(repository.findByRegion(region), region, destination, properties.serveDrafts, answer)
                ?: throw NotFoundException(NOT_FOUND_DETAIL)
        // S9: impossible after a successful validation; the key is public content, never a person's data.
        answer.missingKeys.forEach {
            log.warn(
                "Checklist {} {}: no active directory entry has the call target key {}",
                region,
                destination,
                it,
            )
        }
        return view
    }

    companion object {
        /** S2: the same detail whatever the reason (absent, withdrawn, draft), so that a draft is never revealed. */
        const val NOT_FOUND_DETAIL = "No checklist for this region and destination"

        private val log = LoggerFactory.getLogger(ChecklistService::class.java)
    }
}
