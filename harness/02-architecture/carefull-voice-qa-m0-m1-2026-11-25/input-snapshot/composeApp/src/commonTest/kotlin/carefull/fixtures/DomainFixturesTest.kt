package carefull.fixtures

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DomainFixturesTest {
    @Test
    fun contentFixtureIsValidationOnlyAndSourceComplete() {
        assertTrue(DomainFixtures.content.validationOnly)
        assertEquals(emptyList(), DomainFixtures.content.missingSourceFields())
    }

    @Test
    fun missingSourceFieldIsDetected() {
        assertEquals(listOf("version_or_revised_on"), DomainFixtures.contentMissingVersion.missingSourceFields())
    }

    @Test
    fun deliveryFixtureUsesOnlySyntheticIdentifiers() {
        assertTrue(DomainFixtures.delivery.syntheticContentId.startsWith("synthetic-"))
        assertTrue(DomainFixtures.delivery.latencySeconds >= 0)
    }
}
