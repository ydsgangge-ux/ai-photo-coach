package com.customcamera.app.coach.scene

import com.customcamera.app.coach.TuningParams

/** What kind of shot this is — drives the suggested looks and the UI accent. */
enum class SceneCondition {
    /** Nothing distinctive; no look is pushed. */
    EVERYDAY,
    PORTRAIT,
    FOOD,
    PET,
    SUNSET,
    NIGHT,
    BACKLIT,
    NATURE,
    WATER,
    SNOW,
    CITY,
}

/** Everything one classification round knows about the scene. */
data class SceneEvidence(
    /** ML Kit image labels (English names) → confidence. Empty when no labeler is used. */
    val labels: Map<String, Float>,
    val stats: FrameStats?,
    /** Largest face as a fraction of the view; 0 = none. */
    val faceAreaFraction: Float,
)

/**
 * Turns noisy per-round evidence into a stable [SceneCondition]: a new condition must win
 * [TuningParams.SCENE_CONFIRM_ROUNDS] rounds in a row.
 */
class SceneClassifier {
    var current = SceneCondition.EVERYDAY
        private set

    private var candidate = SceneCondition.EVERYDAY
    private var rounds = 0

    fun update(evidence: SceneEvidence): SceneCondition {
        val winner = best(evidence)
        if (winner == current) {
            rounds = 0
            candidate = current
            return current
        }
        rounds = if (winner == candidate) rounds + 1 else 1
        candidate = winner
        if (rounds >= TuningParams.SCENE_CONFIRM_ROUNDS) {
            current = winner
            rounds = 0
        }
        return current
    }

    fun reset() {
        current = SceneCondition.EVERYDAY
        candidate = SceneCondition.EVERYDAY
        rounds = 0
    }

    companion object {
        /** The strongest condition for a single round of evidence. */
        fun best(e: SceneEvidence): SceneCondition {
            if (e.stats != null && e.stats.meanLuma < TuningParams.SCENE_COVERED_LUMA) {
                return SceneCondition.EVERYDAY
            }
            var winner = SceneCondition.EVERYDAY
            var top = TuningParams.SCENE_MIN_SCORE
            fun offer(condition: SceneCondition, score: Float) {
                if (score > top) {
                    top = score
                    winner = condition
                }
            }
            for ((condition, names) in LABELS) {
                offer(condition, names.maxOf { e.labels[it] ?: 0f })
            }
            // Faces are more reliable than labels, but a very confident food label still wins.
            if (e.faceAreaFraction >= TuningParams.SCENE_FACE_AREA_FRACTION) {
                offer(SceneCondition.PORTRAIT, FACE_SCORE)
            }
            e.stats?.let { s ->
                if (s.meanLuma < TuningParams.SCENE_NIGHT_LUMA &&
                    s.darkFraction > TuningParams.SCENE_NIGHT_DARK_FRACTION
                ) {
                    offer(SceneCondition.NIGHT, NIGHT_SCORE)
                } else if (s.brightFraction > TuningParams.SCENE_BACKLIT_BRIGHT_FRACTION &&
                    s.darkFraction > TuningParams.SCENE_BACKLIT_DARK_FRACTION
                ) {
                    offer(SceneCondition.BACKLIT, BACKLIT_SCORE)
                } else if (s.warmth > TuningParams.SCENE_SUNSET_WARMTH && s.meanLuma in 0.18f..0.78f) {
                    // Warm low light without labels still reads as golden hour.
                    offer(SceneCondition.SUNSET, WARM_SCORE)
                }
                if (s.blueFraction >= TuningParams.SKY_BLUE_FRACTION) {
                    offer(SceneCondition.WATER, WATER_SCORE + s.blueFraction * BLUE_BONUS)
                }
            }
            offerSky(e, ::offer)
            return winner
        }

        /**
         * ML Kit labels any smooth pale surface "Sky". It counts only next to another outdoor label
         * or when enough of the picture is blue, and never next to furniture.
         */
        private fun offerSky(e: SceneEvidence, offer: (SceneCondition, Float) -> Unit) {
            val sky = e.labels["Sky"] ?: return
            if (INDOOR.any { it in e.labels }) return
            val outdoors = OUTDOOR.any { it in e.labels }
            val blue = (e.stats?.blueFraction ?: 0f) >= TuningParams.SKY_BLUE_FRACTION
            // Warm light alone could be a lamp, so sunset needs an outdoor label.
            if (outdoors && e.stats != null && e.stats.warmth > TuningParams.SCENE_SUNSET_WARMTH) {
                offer(SceneCondition.SUNSET, sky + SUNSET_BONUS)
            } else if (outdoors || blue) {
                offer(SceneCondition.WATER, sky)
            }
        }

        private const val FACE_SCORE = 0.85f
        private const val NIGHT_SCORE = 0.9f
        private const val BACKLIT_SCORE = 0.62f
        private const val WARM_SCORE = 0.65f
        private const val WATER_SCORE = 0.6f
        private const val BLUE_BONUS = 0.2f
        private const val SUNSET_BONUS = 0.05f

        /** Seen together with one of these, "Sky" is believed. */
        private val OUTDOOR = setOf(
            "Beach", "Lake", "River", "Reef", "Sailboat", "Boat", "Pier", "Lighthouse",
            "Mountain", "Volcano", "Cliff", "Canyon", "Desert", "Dune", "Sand", "Field",
            "Prairie", "Farm", "Forest", "Skyline", "Skyscraper", "Rainbow", "Sunset",
        )

        /** Seen together with one of these, "Sky" is a ceiling or a wall. */
        private val INDOOR = setOf(
            "Room", "Wall", "Bathroom", "Bedroom", "Kitchen", "Couch", "Loveseat", "Bunk bed",
            "Desk", "Chair", "Curtain", "Shelf", "Cabinetry", "Drawer", "Countertop",
            "Lampshade", "Television", "Computer", "Mobile phone", "Whiteboard", "Tile",
            "Pillow", "Cushion", "Sink", "Paper",
        )

        /** Names from ML Kit's default label map. */
        private val LABELS: Map<SceneCondition, List<String>> = mapOf(
            SceneCondition.FOOD to listOf(
                "Food", "Cuisine", "Meal", "Lunch", "Supper", "Fast food", "Pizza", "Sushi",
                "Bento", "Pho", "Cake", "Cookie", "Icing", "Gelato", "Bread", "Pie", "Fruit",
                "Vegetable", "Coffee", "Cappuccino", "Juice", "Wine", "Cheeseburger", "Hot dog",
                "Couscous",
            ),
            SceneCondition.PET to listOf("Pet", "Cat", "Dog", "Animal"),
            SceneCondition.SUNSET to listOf("Sunset"),
            SceneCondition.NIGHT to listOf(
                "Fireworks", "Neon", "Nightclub", "Moon", "Star", "Aurora", "Sparkler",
            ),
            SceneCondition.NATURE to listOf(
                "Forest", "Jungle", "Garden", "Plant", "Flora", "Flower", "Petal", "Mountain",
                "Waterfall", "Canyon", "Cliff",
            ),
            SceneCondition.WATER to listOf(
                "Beach", "Lake", "River", "Pool", "Reef", "Sailboat", "Pier", "Underwater",
            ),
            SceneCondition.SNOW to listOf(
                "Glacier", "Iceberg", "Icicle", "Skiing", "Snowboarding", "Sledding",
            ),
            SceneCondition.CITY to listOf(
                "Skyline", "Skyscraper", "Building", "Bridge", "Tower", "Road", "Castle",
                "Cathedral", "Church", "Mosque", "Temple", "Place",
            ),
        )
    }
}
