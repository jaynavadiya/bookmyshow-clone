rootProject.name = "bookmyshow-clone"

pluginManagement {
    includeBuild("build-logic")
}

include(
    ":libs:event-contracts",
    ":libs:messaging",
    ":services:api-gateway",
    ":services:catalog-service",
    ":services:booking-service",
    ":services:payment-service",
)
