rootProject.name = "bookmyshow-clone"

pluginManagement {
    includeBuild("build-logic")
}

include(
    ":services:api-gateway",
    ":services:catalog-service",
    ":services:booking-service",
    ":services:payment-service",
)
