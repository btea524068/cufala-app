package tw.aliang.kaiche.core

/** Every value the user can change. Defaults match the approved design. */
data class AlertSettings(
    val firstM: Map<RoadType, Int> = mapOf(RoadType.FREEWAY to 1000, RoadType.EXPRESSWAY to 800, RoadType.GENERAL to 500),
    val secondM: Map<RoadType, Int> = mapOf(RoadType.FREEWAY to 300, RoadType.EXPRESSWAY to 300, RoadType.GENERAL to 150),
    val overKmh: Int = 5,
    val sameDirectionOnly: Boolean = true,
    val minSpeedKmh: Int = 20,
    val aheadKm: Int = 10,
    val jamKmh: Int = 40
)
