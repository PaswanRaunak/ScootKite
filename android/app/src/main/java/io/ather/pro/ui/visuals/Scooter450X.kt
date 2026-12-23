package io.ather.pro.ui.visuals

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import io.ather.pro.R

/** One side elevation for both 450X battery sizes. Paint changes never alter the geometry. */
internal fun paint450X(drawable: Int): Color? = when (drawable) {
    R.drawable.scooter_450x_still_white -> Color(0xFFF6F8F9)
    R.drawable.scooter_450x_cosmic_black -> Color(0xFF2A2D32)
    R.drawable.scooter_450x_space_grey -> Color(0xFF858C91)
    R.drawable.scooter_450x_lunar_grey -> Color(0xFFC8CDD1)
    R.drawable.scooter_450x_true_red -> Color(0xFFD3122C)
    R.drawable.scooter_450x_stealth_blue -> Color(0xFF3C5064)
    R.drawable.scooter_450x_hyper_sand -> Color(0xFFC6A56E)
    else -> null
}

private fun ImageVector.Builder.panel(path: String, fill: Brush) {
    addPath(PathParser().parsePathString(path).toNodes(), fill = fill)
}

private fun ImageVector.Builder.panel(path: String, color: Long) =
    panel(path, SolidColor(Color(color)))

private fun ImageVector.Builder.line(path: String, color: Long, width: Float) {
    addPath(PathParser().parsePathString(path).toNodes(), stroke = SolidColor(Color(color)),
        strokeLineWidth = width, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round)
}

private fun circle(x: Float, y: Float, r: Float) =
    "M${x-r} $y a$r $r 0 1 0 ${2*r} 0 a$r $r 0 1 0 ${-2*r} 0Z"

private fun ImageVector.Builder.wheel(front: Boolean, trim: Long) {
    panel(circle(0f, 0f, 32f), Brush.verticalGradient(
        listOf(Color(0xFF353C40), Color(0xFF10141A), Color(0xFF15191D)), -32f, 32f))
    line(circle(0f, 0f, 31.5f), 0xFF101418, .9f)
    line(circle(0f, 0f, 29.5f), 0xFF40454B, .55f)
    line(circle(0f, 0f, 27f), 0xFF0A0D10, 1.6f)
    line(circle(0f, 0f, 24.7f), 0xFF555C62, 1f)
    line(circle(0f, 0f, 22f), 0xFF05090D, 3f)
    line(circle(0f, 0f, 22.8f), trim, .85f)
    panel(circle(0f, 0f, 20.5f), 0xFF1B2025)
    repeat(5) { i ->
        group(rotate = i * 72f) {
            panel("M-5 -20 L-3 -12 L-5 -7 L-13 -16 Q-9 -20 -5 -20Z", 0xFF090D11)
            panel("M-3 -20 L1 -8 L9 -18 Q6 -20 -3 -20Z", 0xFF080C10)
            panel("M-5 -21 L-1 -10 L10 -19 L13 -17 L2 -5 L2 0 L-3 -2 L-7 -19Z", 0xFF383F45)
            line("M-5 -20 L-1 -9 L10 -18", 0xFF777F82, .72f)
        }
    }
    if (front) {
        line(circle(0f, 0f, 12.2f), 0xFF919799, 3.3f)
        line(circle(0f, 0f, 14f), 0xFF474F54, .6f)
        repeat(12) { i ->
            group(rotate = i * 30f) {
                panel(circle(0f, 12.3f, .78f), 0xFF2A3034)
                if (i % 2 == 0) line("M0 10 L-2 3", 0xFF777F86, 1.8f)
            }
        }
    }
    panel(circle(0f, 0f, 6.7f), 0xFF161B1F)
    line(circle(0f, 0f, 5f), 0xFF636D73, 1.3f)
}

internal fun scooter450X(paint: Color): ImageVector {
    val shadow = lerp(paint, Color(0xFF1A2932), .33f)
    val edge = lerp(paint, Color.White, .28f)
    val frame = if (paint == Color(0xFFF6F8F9)) 0xFF51DC97 else 0xFF363D43
    val graphite = 0xFF1B2025
    val rubber = 0xFF0F1216
    val alloy = 0xFF88939B
    val shell = Brush.linearGradient(listOf(edge, paint, shadow), Offset(111f, 102f), Offset(101f, 141f))
    val apron = Brush.linearGradient(listOf(shadow, paint, edge), Offset(211f, 101f), Offset(235f, 114f))
    val vector = ImageVector.Builder("450X", 256.dp, 168.dp, 256f, 168f)
    vector.group(translationX = -41f, translationY = -43f) {
        panel("M48 202 Q158 196 294 202 Q191 211 48 202Z", 0x350B1719)
        panel("M61 202 Q91 199 129 202 Q97 205 61 202Z M224 202 Q258 199 292 202 Q256 205 224 202Z", 0x80081011)
        group(translationX = 92f, translationY = 170f) { wheel(false, frame) }
        group(translationX = 258f, translationY = 170f) { wheel(true, frame) }

        // Rear hugger, tail bracket and plate.
        panel("M53 164 C57 141 72 130 94 131 Q112 132 121 145 L114 146 Q87 123 63 150 L59 165Z", graphite)
        line("M59 148 Q74 126 103 134", 0xFF4B565F, 1.6f)
        panel("M49 111 L63 117 L72 121 L61 127 L57 148 L48 151 L53 127 L46 123Z", rubber)
        panel("M51 128 L58 130 L52 147 L45 146Z", 0xFF414A50)
        line("M57 137 L80 132 L96 116 M53 153 L92 170", graphite, 3f)
        line("M55 154 L91 171", 0xFF53606C, .9f)
        panel("M48 117 L54 119 L52 122 L47 121Z", 0xFFFF5037)

        // Cast swing arm, belt cover, suspension and rider footrest.
        panel("M88 161 L131 146 Q147 140 154 154 L147 176 L93 179 Q78 177 88 161Z", rubber)
        panel("M92 161 L138 152 L151 159 L139 169 L94 177 Q83 176 86 167Z", 0xFF39434D)
        panel("M98 165 L133 157 L143 160 L133 165 L99 173Z", 0xFF1C2328)
        line("M94 162 L134 154", 0xFF717A82, 1.1f)
        line("M104 168 L133 161", 0xFF505960, 1.4f)
        panel(circle(92f,170f,6f), 0xFF12181E)
        panel(circle(92f,170f,3.1f), alloy)
        panel(circle(92f,170f,1.6f), graphite)
        line("M100 123 L121 155", 0xFF191E24, 8.5f)
        line("M101 123 L121 155", alloy, 3f)
        repeat(7) { i ->
            group(translationX = i * 2.15f, translationY = i * 3.25f) {
                line("M101 137 L110 132", 0xFF303A40, 2.9f)
                line("M101 136 L110 131", 0xFFA9B2B7, 1.1f)
            }
        }
        panel("M121 136 L144 140 L166 164 L150 178 L129 176 L121 165 L127 154Z", graphite)
        panel(circle(137f,162f,11f), 0xFF303A41)
        panel(circle(137f,162f,7.5f), rubber)
        panel(circle(137f,162f,4.8f), 0xFF4B555B)
        line("M121 175 L132 180 L154 180", rubber, 3f)

        // Front disc, telescopic fork and the close-fitting split mudguard.
        panel("M231 113 L239 110 L256 152 L247 157Z", 0xFF282E33)
        line("M234 113 L251 153", 0xFFADB6B7, 4.3f)
        line("M236 114 L249 146", 0xFFE7EDE9, 1.2f)
        panel("M220 154 Q231 129 259 130 L270 133 L271 137 Q241 129 225 157Z", rubber)
        panel("M237 136 C247 129 268 126 284 141 L270 138 L255 138 L246 143Z", SolidColor(paint))
        panel("M239 136 Q260 130 283 141 L269 139 L252 139 L245 145Z", SolidColor(shadow))
        panel("M239 136 L248 134 L262 171 L256 175 L246 157Z", graphite)
        line("M244 138 L257 168", 0xFF52606B, 2.2f)
        panel("M239 158 L247 153 L252 161 L246 172 L240 170Z", 0xFF282C32)
        panel(circle(258f,170f,4.8f), graphite)
        panel(circle(258f,170f,2.4f), alloy)
        panel(circle(258f,170f,1.1f), rubber)

        // Open step-through, narrow floor and exposed frame under the seat.
        panel("M67 109 L149 112 Q160 116 156 132 L154 146 L201 146 L226 91 L241 103 L222 151 L209 173 L151 173 L135 154 L124 139 L85 118Z", rubber)
        panel("M82 113 L143 121 L136 144 L123 142 L97 124Z", 0xFF3A4348)
        panel("M124 143 L145 148 L169 150 L204 150 L197 168 L153 168 L132 157Z", 0xFF252D32)
        panel("M132 147 Q160 152 205 149 L199 157 L158 157Z", 0xFF535E65)
        line("M151 147 L202 147 L210 133", 0xFF626C72, 1.4f)
        panel("M146 160 L212 160 L207 170 L151 170Z", 0xFF151B21)
        line("M129 141 L145 159 L198 159 Q205 159 208 153 L222 120", frame, 2.4f)
        line("M183 164 L198 164", 0xFF505A60, .9f)
        panel("M118 138 L136 139 L140 145 L124 143Z", 0xFF0C1013)
        line("M121 140 L133 141", 0xFF7B8385, 1.2f)

        // Blade-like tail, stepped saddle and black pillion rail.
        panel("M46 93 Q46 90 51 90 L101 98 L109 102 L101 103 L51 96 L48 102Z", graphite)
        line("M50 91 L90 97", 0xFF5B6367, 1f)
        panel("M61 99 L66 92 Q68 89 77 90 C95 91 106 96 120 101 C135 106 150 103 158 108 Q163 113 154 120 L126 122 L92 107Z", 0xFF12171B)
        panel("M66 94 Q69 89 82 92 Q103 95 121 102 Q133 106 153 107 Q121 110 110 106Z", 0xFF394047)
        line("M80 91 Q97 93 117 100 Q129 105 151 106", 0xFF545D63, .9f)
        panel("M50 95 L107 105 L144 115 L156 114 Q160 116 153 129 L146 149 L132 143 L124 131 L84 117 L59 108Z", shell)
        panel("M50 95 L106 104 L136 112 L155 114 L149 118 L107 108 L62 101Z", SolidColor(edge))
        panel("M59 106 L112 119 L142 134 L133 142 L122 131 L84 118Z", SolidColor(shadow))
        panel("M51 98 L65 101 L77 111 L62 108Z", 0xFFFE4D36)
        panel("M53 101 L65 104 L72 110 L60 107Z", 0xFFC32D28)
        line("M50 96 L63 99 L73 105", 0xFFFFC4AD, 1f)
        panel("M69 100 L108 107 L141 115 L137 117 L82 105Z", graphite)
        panel("M112 114 L134 119 L141 124 L133 126Z", frame)
        panel("M139 133 L153 119 L144 146 L132 141Z", SolidColor(lerp(paint, shadow, .6f)))
        line("M123 131 L134 142 L145 148", 0xFF576167, .75f)
        // Small 450X flank badge, drawn as strokes to keep it crisp at widget scale.
        line("M96 111 L93 114 L97 115 M96 113 L95 116 M102 113 L99 112 L98 114 L101 115 L100 117 L97 116 M104 113 L107 114 L106 118 L103 117Z", 0xFF657078, .74f)
        line("M108 114 L111 119 M112 115 L107 118", 0xFF14A475, .9f)

        // Tall angular apron. The thin lighting strip runs down the leading edge.
        panel("M225 79 L239 80 L247 101 L226 133 L213 162 L207 170 L193 170 L203 155 L217 115 L222 102 L219 90Z", 0xFF1D262C)
        panel("M222 92 L227 91 L231 108 L210 155 L200 160 L218 111Z", 0xFF364047)
        panel("M220 85 L231 83 Q247 87 252 96 L249 108 L235 119 L222 146 L210 169 L194 171 L203 159 L217 122 L225 101Z", apron)
        panel("M219 85 L233 89 L251 96 L245 98 L228 94Z", SolidColor(edge))
        panel("M227 97 L234 100 L227 121 L207 161 L201 166 L221 112Z", SolidColor(shadow))
        panel("M233 102 L249 98 L242 110 L227 125Z", SolidColor(edge))
        panel("M249 96 L253 96 L251 105 L242 116 L232 122 L239 111Z", 0xFF28343B)
        panel("M249 99 L251 98 L249 105 L237 117Z", 0xFFD5F8FF)
        line("M249 101 L247 106 L239 115", 0xFFFFFFFF, 1.5f)
        panel("M228 122 L235 117 L214 162 L208 168 L218 144Z", SolidColor(shadow))
        line("M220 134 L210 158 L202 166", 0xFF59666C, .85f)
        panel("M232 96 L250 95 L248 97 L234 98Z", 0xFF414B52)

        // Compact instrument pod, brake lever, and the two swept mirror stalks.
        panel("M220 84 L210 75 L214 71 L230 73 L239 82 L235 87Z", graphite)
        panel("M211 70 L214 70 L220 79 L217 80Z", 0xFF55606A)
        line("M223 75 L217 58 L209 54", graphite, 2.4f)
        line("M235 75 L240 56 L247 51", graphite, 2.5f)
        panel("M198 51 Q203 47 213 51 L218 56 Q213 60 203 59 L199 57Z", 0xFF242B31)
        panel("M241 50 Q249 46 256 49 L255 54 Q250 58 240 56Z", 0xFF242B31)
        line("M200 51 Q207 49 213 52 M243 50 L254 49", 0xFF566168, 1.2f)
        panel("M206 74 L216 71 L221 77 L227 74 L236 72 L245 75 L248 79 L240 84 L223 81 L209 78Z", graphite)
        panel("M224 76 L239 73 L246 76 L247 79 L233 78Z", SolidColor(paint))
        panel("M234 81 L244 81 L237 86 L225 83Z", SolidColor(shadow))
        line("M207 76 L221 77", rubber, 3.4f)
        line("M218 79 L204 82", 0xFF343B3F, 1.4f)
    }
    return vector.build()
}
