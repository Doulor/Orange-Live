package live.orange

import org.junit.Assert.*
import org.junit.Test
import androidx.compose.ui.graphics.luminance

class MotionTest {
    @Test fun orangeIsSaturatedEvenInTheHighlight() {
        val tint=petTints.first()
        assertTrue(tint.body.red>.97f && tint.body.green in .39f.. .55f && tint.body.blue<.10f)
        assertTrue(tint.pearl.green<.78f && tint.pearl.blue<.32f)
    }
    @Test fun lightCompanionsHaveDistinctReadableFaces() {
        assertEquals(6,petTints.map {it.body}.distinct().size)
        for(tint in petTints) {
            assertTrue(tint.name,(tint.body.luminance()+.05f)/(tint.ink.luminance()+.05f)>4.5f)
            assertTrue(tint.name,languages.all {it.text(tint.name).isNotBlank()})
        }
    }
    @Test fun orderedPixelsRiseFromBottomAndAreOffInSilence() {
        assertEquals(0f,pixelLight(0,0,0f),0f)
        val on=(0..15).count {pixelLight(it%4,it/4,.5f)>.3f}
        assertEquals(8,on)
    }
    @Test fun rapidTapsAddMomentumWithoutResettingOrientation() {
        val spin=SpinMotion()
        var now=1_000_000_000L
        repeat(16){
            val before=spin.angle(now)
            spin.tap(now)
            assertEquals(before,spin.angle(now),.0001f)
            assertTrue(spin.angle(now+20_000_000L)>before)
            now+=145_000_000L
        }
        val settled=spin.angle(now+3_000_000_000L)
        assertEquals(1f,kotlin.math.cos(settled),.001f)
        assertTrue(settled<16*6.29f)
    }
    @Test fun travelIsIndependentOfTextureAndHaloHasRoomOnEveryFrame() {
        val p=OrbPose()
        for(i in 0..960) {
            val time=i/120f
            p.update(time,time%2f,1f,-1f,i%2==0,false,true,false,1f,false)
            assertTrue(orbRadius(1000f,maxOf(p.rx,p.ry))*1.64f < 500f)
            for(dx in listOf(-4000f,0f,4000f)) {
                val x=stageAxis(1080f,360f,540f+dx)
                assertTrue(x in 180f..900f)
            }
        }
        assertTrue(stageAxis(1800f,320f,5000f)-stageAxis(1800f,320f,-5000f)>1100f)
    }
    @Test fun everyCompactPoseFitsTheSquareEvenAtDragExtremes() {
        val pose=OrbPose()
        val moods=mutableSetOf<Expression>()
        var minY=1f; var maxY=0f
        for(i in 0..2400) {
            val t=i/120f
            for(pull in listOf(-1f,0f,1f)) {
                pose.update(t,t%6f,pull,-pull,false,false,false,false,0f,false)
                assertTrue(pose.x-pose.rx>=0f && pose.x+pose.rx<=1f)
                assertTrue(pose.y-pose.ry>=0f && pose.y+pose.ry<=1f)
                if(pull==0f) { minY=minOf(minY,pose.y); maxY=maxOf(maxY,pose.y); moods.add(pose.expression) }
            }
        }
        assertTrue(maxY-minY>.12f)
        assertTrue(moods.containsAll(listOf(Expression.Happy,Expression.Curious,Expression.Rest)))
    }
    @Test fun voiceAndAttentionOverrideIdleAndReducedMotionStaysStill() {
        val pose=OrbPose()
        pose.update(2f,4f,0f,0f,false,false,false,true,0f,false)
        assertEquals(Expression.Thinking,pose.expression)
        pose.update(1f,4f,0f,0f,false,true,false,false,0f,false)
        assertEquals(Expression.Listening,pose.expression)
        pose.update(2f,4f,0f,0f,false,true,true,false,.8f,false)
        assertEquals(Expression.Talking,pose.expression)
        assertTrue(pose.mouth>.65f)
        pose.update(4f,6f,0f,0f,false,false,false,false,0f,true)
        assertEquals(.5f,pose.x,.001f); assertEquals(.5f,pose.y,.001f)
        assertEquals(0f,pose.roll,.001f)
    }
}
