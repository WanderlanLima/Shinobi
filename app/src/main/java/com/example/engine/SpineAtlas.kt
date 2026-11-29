package com.example.engine

import com.example.model.SpineRegionDef

/** Leitura dos arquivos de efeito (atlas + texturas), sem dependências do Android. */
object SpineAtlas {

    private val IMAGE_NAME = Regex("\\.(png|webp)$", RegexOption.IGNORE_CASE)

    /**
     * Retorna os nomes das páginas (texturas), na ordem, e os recortes de cada uma.
     * As linhas sem recuo com ":" (`size:`, `format:`, `filter:`, `repeat:`) são
     * propriedades da página: não contam como página nem como recorte.
     */
    fun parse(atlasText: String): Pair<List<String>, Map<String, SpineRegionDef>> {
        val lines = atlasText.split(Regex("\\r?\\n"))
        val pageNames = mutableListOf<String>()
        val regions = LinkedHashMap<String, SpineRegionDef>()
        var currentRegion: String? = null
        var curX = 0; var curY = 0; var curW = 0; var curH = 0
        var curOw = 0; var curOh = 0; var curOx = 0; var curOy = 0
        var curRotate = false

        fun flushRegion() {
            val reg = currentRegion
            if (reg != null && pageNames.isNotEmpty() && curW > 0 && curH > 0) {
                regions[reg] = SpineRegionDef(
                    p = pageNames.size - 1,
                    x = curX,
                    y = curY,
                    w = curW,
                    h = curH,
                    ow = if (curOw > 0) curOw else curW,
                    oh = if (curOh > 0) curOh else curH,
                    ox = curOx,
                    oy = curOy,
                    rotate = curRotate,
                )
            }
            currentRegion = null
            curX = 0; curY = 0; curW = 0; curH = 0
            curOw = 0; curOh = 0; curOx = 0; curOy = 0; curRotate = false
        }

        fun isPageProperty(line: String): Boolean {
            val low = line.lowercase()
            return low.startsWith("size:") || low.startsWith("format:") || low.startsWith("filter:")
        }

        for (i in lines.indices) {
            val raw = lines[i]
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) {
                flushRegion()
                continue
            }
            val indented = raw.startsWith(" ") || raw.startsWith("\t")
            if (!indented) {
                flushRegion()
                val next = lines.getOrNull(i + 1).orEmpty()
                when {
                    IMAGE_NAME.containsMatchIn(trimmed) -> pageNames.add(trimmed)
                    trimmed.contains(':') -> Unit
                    isPageProperty(next) -> pageNames.add(trimmed)
                    else -> currentRegion = trimmed
                }
            } else if (currentRegion != null) {
                val colon = trimmed.indexOf(':')
                if (colon > 0) {
                    val k = trimmed.substring(0, colon).trim().lowercase()
                    val v = trimmed.substring(colon + 1).trim()
                    val nums = v.split(',').mapNotNull { it.trim().toIntOrNull() }
                    when (k) {
                        "rotate" -> curRotate = (v == "true" || v == "90")
                        "xy" -> if (nums.size >= 2) { curX = nums[0]; curY = nums[1] }
                        "size" -> if (nums.size >= 2) { curW = nums[0]; curH = nums[1] }
                        "orig" -> if (nums.size >= 2) { curOw = nums[0]; curOh = nums[1] }
                        "offset" -> if (nums.size >= 2) { curOx = nums[0]; curOy = nums[1] }
                    }
                }
            }
        }
        flushRegion()
        return pageNames to regions
    }

    /** Contagem usada para descobrir se uma textura foi exportada com alfa pré-multiplicado. */
    class AlphaProbe {
        private var semiTransparent = 0
        private var brighterThanAlpha = 0

        /** Recebe pixels ARGB exatamente como estão gravados no arquivo. */
        fun add(argb: IntArray) {
            for (c in argb) {
                val a = c ushr 24
                if (a <= 10 || a >= 200) continue
                semiTransparent++
                val brightest = maxOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
                // folga para a compressão com perdas do WebP
                if (brightest > a + 8) brighterThanAlpha++
            }
        }

        /**
         * Com alfa pré-multiplicado nenhuma cor passa do alfa. Sem amostras suficientes,
         * assume alfa comum (o comportamento padrão do Android).
         */
        val isPremultiplied: Boolean
            get() = semiTransparent >= 200 && brighterThanAlpha <= semiTransparent / 200
    }
}
