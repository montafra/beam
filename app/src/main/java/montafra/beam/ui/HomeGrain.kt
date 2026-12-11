package montafra.beam.ui

import android.graphics.Bitmap
import android.graphics.Color

/** Alpha the grain tile is drawn at over home's background (skipped in OLED). */
internal const val homeGrainAlpha = 22

/**
 * The noise tile home's background grain repeats: white specks of random alpha, from a fixed
 * seed so every draw - home's and the hero widget's - gets the same texture.
 */
internal fun homeGrainBitmap(): Bitmap {
    val sz = 256
    val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
    val rng = java.util.Random(42L)
    val px = IntArray(sz * sz) {
        Color.argb(rng.nextInt(55).coerceIn(0, 255), 255, 255, 255)
    }
    bmp.setPixels(px, 0, sz, 0, 0, sz, sz)
    return bmp
}
