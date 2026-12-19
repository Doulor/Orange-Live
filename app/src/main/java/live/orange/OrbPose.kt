package live.orange

import kotlin.math.*

internal enum class Expression { Rest, Curious, Happy, Dizzy, Surprised, Thinking, Listening, Talking, Sleepy }

/** Unit-square geometry shared by the GL renderer and the low-power Canvas path. */
internal class OrbPose {
    var x=.5f; var y=.5f; var rx=.34f; var ry=.34f
    var roll=0f; var turn=0f; var gazeX=0f; var gazeY=0f
    var eyes=1f; var mouth=0f; var smile=0f; var focus=0f; var dizzy=0f
    var expression=Expression.Rest

    private fun hop(phase:Float,start:Float,duration:Float):Float {
        val u=((phase-start)/duration).coerceIn(0f,1f)
        return 4f*u*(1f-u)
    }
    private fun pulse(phase:Float,center:Float,width:Float):Float {
        val d=(phase-center)/width
        return exp(-d*d)
    }
    fun update(time:Float, sinceTap:Float, dx:Float, dy:Float, dragging:Boolean,
               listening:Boolean, talking:Boolean, thinking:Boolean, volume:Float, reduced:Boolean) {
        val t=if(reduced) 0f else time
        val elapsed=if(reduced) 10f else sinceTap
        val cycle=t%8f
        val play=if(listening || talking || thinking) .25f else 1f
        val v=volume.coerceIn(0f,1f)
        val jump=play*(hop(cycle,1.6f,.78f)+.54f*hop(cycle,2.38f,.51f)+.7f*hop(cycle,5.66f,.68f))
        val tapHop=hop(elapsed,0f,.76f)+.36f*hop(elapsed,.76f,.36f)
        val airborne=max(jump,tapHop)
        val impact=play*(pulse(cycle,1.54f,.09f)+pulse(cycle,2.38f,.065f)+.6f*pulse(cycle,2.90f,.08f)+pulse(cycle,6.34f,.075f))
        val squash=.105f*impact+.12f*pulse(elapsed,.76f,.062f)-.046f*airborne+if(dragging) .05f else 0f
        val breath=1f+.014f*sin(t*2.05f)+if(talking) .044f*v else 0f
        val r=.338f*breath
        rx=if(reduced) .338f else r*(1f+squash)
        ry=if(reduced) .338f else r*(1f-squash)
        x=if(reduced) .5f else (.5f+play*(.069f*sin(t*1.21f)+.03f*sin(t*2.4f))+.23f*dx).coerceIn(rx+.02f,1f-rx-.02f)
        y=if(reduced) .5f else (.542f+.015f*sin(t*1.79f)-.166f*airborne+.025f*impact+.23f*dy).coerceIn(ry+.02f,1f-ry-.02f)
        turn=.10f*sin(t*.9f)+dx*.46f
        roll=if(reduced) 0f else .09f*sin(1.5f*t)+.22f*dx+when {
            listening -> .18f+.035f*v
            thinking -> -.17f
            else -> .14f*airborne*sin(5f*t)
        }
        expression=when {
            talking -> Expression.Talking
            dragging -> Expression.Surprised
            thinking -> Expression.Thinking
            listening -> Expression.Listening
            elapsed<.72f -> Expression.Surprised
            elapsed<1.22f -> Expression.Dizzy
            elapsed<2.05f || cycle in 2.34f..3.01f -> Expression.Happy
            cycle in 4.25f..5.62f -> Expression.Curious
            cycle in 6.9f..7.63f -> Expression.Sleepy
            else -> Expression.Rest
        }
        val blink=(abs(t%3.73f-1.19f)/.092f).coerceIn(.07f,1f)
        eyes=blink*when(expression) {
            Expression.Curious,Expression.Surprised -> 1.28f
            Expression.Sleepy -> .23f
            Expression.Thinking -> .7f
            else -> 1f
        }
        mouth=when(expression) {
            Expression.Talking -> .27f+.73f*sqrt(v)
            Expression.Surprised -> .89f
            else -> 0f
        }
        smile=if(expression==Expression.Happy) 1f else 0f
        focus=if(expression==Expression.Thinking) .84f else 0f
        dizzy=if(expression==Expression.Dizzy) 1f else 0f
        gazeX=if(thinking) .55f*sin(t*2.4f) else .36f*sin(t*.92f)+dx*.75f
        gazeY=when(expression) {
            Expression.Thinking,Expression.Curious -> .69f
            Expression.Sleepy -> -.52f
            else -> .17f*cos(t*1.3f)-dy*.8f
        }
    }
}

/** At contact sample the current orientation before adding another angular impulse.
 * Limit turns still in flight so frantic taps never leave a long animation backlog. */
internal class SpinMotion {
    private var time=0L
    private var from=0f
    private var target=0f
    private var duration=.86f
    @Synchronized fun angle(now:Long):Float {
        val u=((now-time)*1e-9f/duration).coerceIn(0f,1f)
        return target-(target-from)*(1f-u)*(1f-u)
    }
    @Synchronized fun tap(now:Long) {
        from=angle(now)
        val turn=2f*PI.toFloat()
        val residual=target-from
        target=if(residual>turn*.78f) target else target+turn
        duration=if(residual>.05f) .57f+.11f*((target-from)/turn) else .86f
        time=now
    }
}
