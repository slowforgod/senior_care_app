package carefull.fixtures

/**
 * Synthetic, non-serializable domain fixtures for ContentItem / DeliveryEvent (D-10).
 * No JSON Schema, no wire type, no real health text, no network/UI/DB connection.
 */
data class ContentItemFixture(
    val syntheticId: String,
    val sourceOrganization: String,
    val sourceDocument: String,
    val versionOrRevisedOn: String,
    val validationOnly: Boolean,
) {
    fun missingSourceFields(): List<String> = buildList {
        if (sourceOrganization.isBlank()) add("source_organization")
        if (sourceDocument.isBlank()) add("source_document")
        if (versionOrRevisedOn.isBlank()) add("version_or_revised_on")
    }
}

data class DeliveryEventFixture(
    val syntheticContentId: String,
    val sourceModule: String,
    val variant: String,
    val action: String,
    val atEpochSeconds: Long,
    val latencySeconds: Long,
)

object DomainFixtures {
    val content = ContentItemFixture("synthetic-content-1", "synthetic-org", "synthetic-doc", "2026-01-01", validationOnly = true)
    val contentMissingVersion = content.copy(versionOrRevisedOn = "")
    val delivery = DeliveryEventFixture("synthetic-content-1", "synthetic-module", "fixed", "viewed", 1_791_360_000L, 12L)
}
