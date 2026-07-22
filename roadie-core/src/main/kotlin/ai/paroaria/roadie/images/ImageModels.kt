package ai.paroaria.roadie.images

/**
 * A gpt-image-1 output size. `AUTO` lets the model choose; the three concrete
 * sizes match the app's aspect buckets. [wire] is the exact string the gateway's
 * OpenAI-compatible image routes accept.
 */
public enum class ImageSize(public val wire: String) {
    AUTO("auto"),
    SQUARE("1024x1024"),
    LANDSCAPE("1536x1024"),
    PORTRAIT("1024x1536"),
    ;

    public companion object {
        /**
         * The concrete size whose aspect ratio is closest to [ratio] (width ÷
         * height): `> 1.2` → landscape, `< 0.83` → portrait, otherwise square.
         * Non-finite or non-positive ratios fall back to square.
         */
        public fun forAspectRatio(ratio: Double): ImageSize {
            if (!ratio.isFinite() || ratio <= 0.0) return SQUARE
            return when {
                ratio > 1.2 -> LANDSCAPE
                ratio < 0.83 -> PORTRAIT
                else -> SQUARE
            }
        }
    }
}

/** Background handling for image edits/generations. */
public enum class ImageBackground(public val wire: String) {
    TRANSPARENT("transparent"),
    OPAQUE("opaque"),
    AUTO("auto"),
}

/** Render quality. The app uses `HIGH`. */
public enum class ImageQuality(public val wire: String) {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high"),
    AUTO("auto"),
}
