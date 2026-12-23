package io.github.fpqc.composecontent.sample

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import io.github.fpqc.composecontent.Transition
import io.github.fpqc.composecontent.TurnFrame

/** Deliberately simple AGSL comparison with the compositor's fade. */
internal class DemoBlend : Transition.Shader {
    private val blend by lazy {
        RuntimeShader("""
            uniform shader previous;
            uniform shader nextPage;
            uniform float fraction;
            half4 main(float2 pixel) {
                return mix(previous.eval(pixel), nextPage.eval(pixel), half(fraction));
            }
        """.trimIndent())
    }

    override fun draw(canvas: Canvas, outgoing: Bitmap, incoming: Bitmap, frame: TurnFrame) {
        val clamp = Shader.TileMode.CLAMP
        blend.setInputShader("previous", BitmapShader(outgoing, clamp, clamp))
        blend.setInputShader("nextPage", BitmapShader(incoming, clamp, clamp))
        blend.setFloatUniform("fraction", frame.progress)
        canvas.drawPaint(Paint().apply { shader = blend })
    }
}
