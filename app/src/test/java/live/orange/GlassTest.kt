package live.orange

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Shader
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34])
class GlassTest {
    // A Bitmap Canvas rejects RuntimeShader. tools/check-glass.cjs checks actual pixels.
    @Test fun allMaterialsBindTheRecordedScene() {
        for (mode in 0..3) {
            val lens=optics(240f,100f,50f,1f,mode)
            val input=Bitmap.createBitmap(240,100,Bitmap.Config.ARGB_8888)
            lens.setInputShader("scene",BitmapShader(input,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP))
        }
    }
}
