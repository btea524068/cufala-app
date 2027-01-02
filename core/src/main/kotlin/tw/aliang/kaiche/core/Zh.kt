package tw.aliang.kaiche.core

/**
 * Place names from the phone's address lookup sometimes come back in simplified Chinese
 * (e.g. 「南投县草屯镇」). Everything the app shows must be in traditional Chinese.
 * On Android 10+ the app uses the system's full converter first; this table is the fallback for
 * older phones and covers the characters that appear in Taiwan's county, town and road names.
 */
object Zh {
    /** Simplified characters that never appear in traditional text, with their traditional form. */
    val SIMPLIFIED: Map<Char, Char> = mapOf(
        '县' to '縣', '镇' to '鎮', '乡' to '鄉', '区' to '區', '东' to '東', '湾' to '灣', '龙' to '龍',
        '兴' to '興', '丰' to '豐', '华' to '華', '义' to '義', '宁' to '寧', '园' to '園', '桥' to '橋',
        '国' to '國', '门' to '門', '车' to '車', '场' to '場', '长' to '長', '陆' to '陸', '阳' to '陽',
        '时' to '時', '间' to '間', '头' to '頭', '边' to '邊', '关' to '關', '开' to '開', '发' to '發',
        '处' to '處', '庄' to '莊', '苏' to '蘇', '广' to '廣', '厂' to '廠', '岛' to '島', '乐' to '樂',
        '岭' to '嶺', '罗' to '羅', '凤' to '鳳', '莲' to '蓮', '树' to '樹', '林' to '林', '冈' to '岡',
        '坝' to '壩', '沟' to '溝', '泾' to '涇', '涧' to '澗', '滨' to '濱', '湖' to '湖', '宝' to '寶',
        '万' to '萬', '里' to '里', '号' to '號', '弄' to '弄', '巷' to '巷', '径' to '徑', '环' to '環',
        '线' to '線', '铁' to '鐵', '站' to '站', '医' to '醫', '学' to '學', '会' to '會', '厅' to '廳',
        '馆' to '館', '员' to '員', '荣' to '榮', '贵' to '貴', '胜' to '勝', '农' to '農', '经' to '經',
        '纬' to '緯', '复' to '復', '顺' to '順', '顶' to '頂', '坑' to '坑', '岗' to '崗', '垦' to '墾',
        '兰' to '蘭', '云' to '雲', '凯' to '凱', '历' to '歷', '艺' to '藝', '圣' to '聖', '尔' to '爾',
        '赖' to '賴', '郑' to '鄭', '陈' to '陳', '刘' to '劉', '吴' to '吳', '张' to '張', '黄' to '黃',
        '杨' to '楊', '许' to '許', '谢' to '謝', '叶' to '葉', '萧' to '蕭', '钟' to '鐘', '爱' to '愛',
        '亚' to '亞', '欧' to '歐', '辽' to '遼', '宁' to '寧', '济' to '濟', '汉' to '漢', '骑' to '騎',
    ).filter { it.key != it.value }

    /** Turn any simplified characters in [s] into traditional ones. */
    fun toTraditional(s: String): String {
        if (s.none { it in SIMPLIFIED }) return s
        val b = StringBuilder(s.length)
        for (c in s) b.append(SIMPLIFIED[c] ?: c)
        return b.toString()
    }
}
