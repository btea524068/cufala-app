package tw.aliang.kaiche.core

import org.junit.Test
import org.junit.Assert.assertEquals

class ZhTest {
    @Test fun simplifiedPlaceNamesBecomeTraditional() {
        assertEquals("南投縣草屯鎮", Zh.toTraditional("南投县草屯镇"))
        assertEquals("南投縣南投市", Zh.toTraditional("南投县南投市"))
        assertEquals("臺中市霧峰區", Zh.toTraditional("臺中市霧峰区"))
        assertEquals("彰化縣芬園鄉", Zh.toTraditional("彰化县芬园乡"))
    }
    @Test fun traditionalTextIsLeftAlone() {
        val s = "東南向・彰化縣彰化市彰美路一段"
        assertEquals(s, Zh.toTraditional(s))
        assertEquals("桃園市大園區", Zh.toTraditional("桃園市大園區"))
    }
}
