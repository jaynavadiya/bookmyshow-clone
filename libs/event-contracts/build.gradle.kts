plugins { id("bms.library-conventions") }

// Contracts only: records + constants. Jackson's JsonNode is the one framework type, used by the envelope.
dependencies {
    api("tools.jackson.core:jackson-databind")
}
