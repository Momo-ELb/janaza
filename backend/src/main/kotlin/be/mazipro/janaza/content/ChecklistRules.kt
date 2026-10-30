package be.mazipro.janaza.content

// The rules of a checklist that need its model (M2-11 spec, section 4): `file-name`, `step-id`, `step-order`,
// `reviewed-by` and `published-review` (A2, A3, N11; ADR 0006, amendment of 2026-10-29).

/** File name code of each region (`bxl-inhumation.yaml`). */
val REGION_CODES: Map<Region, String> = mapOf(Region.BRUSSELS to "bxl", Region.FLANDERS to "vl", Region.WALLONIA to "wal")

/** File name code of each destination. */
val DESTINATION_CODES: Map<Destination, String> =
    mapOf(
        Destination.BURIAL_BE to "inhumation",
        Destination.REPATRIATION_MA to "rapatriement-ma",
        Destination.REPATRIATION_TR to "rapatriement-tr",
        Destination.REPATRIATION_OTHER to "rapatriement-autre",
        Destination.UNDECIDED to "pas-encore-decide",
    )

/** The file name of the checklist of [region] and [destination], without its extension: it makes the pair unique. */
fun checklistName(
    region: Region,
    destination: Destination,
): String = "${REGION_CODES.getValue(region)}-${DESTINATION_CODES.getValue(destination)}"

/** The problems of the model rules of [checklist], the content of [file]. */
fun checklistProblems(
    file: ContentFile,
    checklist: Checklist,
): List<Problem> =
    buildList {
        fun add(
            pointer: String,
            message: String,
            rule: String,
        ) = add(Problem(file.path, pointer, message, rule))

        val expected = checklistName(checklist.region, checklist.destination)
        if (file.stem != expected) add("", "the file name must be $expected.yaml, from its region and destination", "file-name")

        val stepIds = checklist.steps.map { it.id }
        stepIds.forEachIndexed { index, id ->
            val first = stepIds.indexOf(id)
            if (first < index) add(pointer("steps", index, "id"), "repeats the id of /steps/$first", "step-id")
            if (id in checklist.retiredStepIds) add(pointer("steps", index, "id"), "is a retired step id, never reused", "step-id")
        }
        val reviewerIds = checklist.reviewers.map { it.id }
        reviewerIds.forEachIndexed { index, id ->
            val first = reviewerIds.indexOf(id)
            if (first < index) add(pointer("reviewers", index, "id"), "repeats the id of /reviewers/$first", "step-id")
        }

        checklist.steps.zipWithNext().forEachIndexed { index, (previous, step) ->
            if (step.moment < previous.moment) {
                add(
                    pointer("steps", index + 1, "moment"),
                    "goes back in time: the moments are NOW, WITHIN_24H, WITHIN_72H, AFTER",
                    "step-order",
                )
            }
        }

        val reviewed =
            checklist.steps.mapIndexed { index, step -> pointer("steps", index, "reviewed_by") to step.reviewedBy } +
                listOfNotNull(checklist.summary?.let { pointer("summary", "reviewed_by") to it.reviewedBy })
        val reviewers = checklist.reviewers.associateBy { it.id }
        reviewed.forEach { (at, ids) ->
            ids.forEachIndexed { index, id ->
                if (id !in reviewers) add(at.child(index), "no entry of reviewers has this id", "reviewed-by")
            }
            val types = ids.mapNotNull { reviewers[it]?.type }.toSet()
            if (checklist.status == ChecklistStatus.PUBLISHED && !types.containsAll(PUBLISHED_REVIEWERS)) {
                add(
                    at,
                    "a PUBLISHED checklist needs a FUNERAL_HOME and a MOSQUE review of each step and of the summary",
                    "published-review",
                )
            }
        }
    }

/** N11: at least one funeral home and one mosque. */
private val PUBLISHED_REVIEWERS = setOf(ReviewerType.FUNERAL_HOME, ReviewerType.MOSQUE)
