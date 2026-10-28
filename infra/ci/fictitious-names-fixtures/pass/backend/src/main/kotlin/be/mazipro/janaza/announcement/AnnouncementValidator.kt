// Fixture of infra/ci/check-fictitious-names.sh --self-test: main code, outside the scope. Its validation messages sit
// next to field names, and the check would report the line marked below if it read main code. Never compiled.
package be.mazipro.janaza.announcement

class AnnouncementValidator {
    fun validate(request: NewAnnouncementRequest): Map<String, String> {
        val errors = mutableMapOf<String, String>()
        if (request.deceasedDisplay != null && !request.consentName) {
            throw InvalidParameterException("deceasedDisplay", "requires consentName = true")
        }
        if (request.deceasedDisplay?.any(Char::isDigit) == true) {
            errors["deceasedDisplay"] = "must not contain digits" // reported if main code were in the scope
        }
        return errors + ParameterError("deceased_display", "must not contain digits").toMap()
    }
}
