package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.R

// IBM Plex لسه موجود كخط احتياطي (ملف واحد، وزن Regular)
val IbmPlexSansArabic = FontFamily(
    Font(R.font.ibm_plex_sans_arabic, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_arabic, FontWeight.Bold)
)

// سبع خطوط، كل واحد بوزنين حقيقيين: Regular 400 و Bold 700
val Cairo = FontFamily(
    Font(R.font.cairo_400, FontWeight.Normal),
    Font(R.font.cairo_700, FontWeight.Bold)
)
val Tajawal = FontFamily(
    Font(R.font.tajawal_400, FontWeight.Normal),
    Font(R.font.tajawal_700, FontWeight.Bold)
)
val Almarai = FontFamily(
    Font(R.font.almarai_400, FontWeight.Normal),
    Font(R.font.almarai_700, FontWeight.Bold)
)
val RubikAr = FontFamily(
    Font(R.font.rubik_400, FontWeight.Normal),
    Font(R.font.rubik_700, FontWeight.Bold)
)
val Alexandria = FontFamily(
    Font(R.font.alexandria_400, FontWeight.Normal),
    Font(R.font.alexandria_700, FontWeight.Bold)
)
val ReadexPro = FontFamily(
    Font(R.font.readexpro_400, FontWeight.Normal),
    Font(R.font.readexpro_700, FontWeight.Bold)
)
val PlexArabic = FontFamily(
    Font(R.font.plex_400, FontWeight.Normal),
    Font(R.font.plex_700, FontWeight.Bold)
)

/** الخطوط المتاحة في الإعدادات: الاسم اللي بيتحفظ ← الـFontFamily */
val TomaFontFamilies: Map<String, FontFamily> = linkedMapOf(
    "Cairo" to Cairo,
    "Tajawal" to Tajawal,
    "Almarai" to Almarai,
    "Rubik" to RubikAr,
    "Alexandria" to Alexandria,
    "Readex Pro" to ReadexPro,
    "IBM Plex Sans Arabic" to PlexArabic
)

val TomaFontNames: List<String> = TomaFontFamilies.keys.toList()

/** الخط المختار حاليًا — تغييره بيعيد تركيب الثيم فورًا من غير إعادة تشغيل. */
object TomaFontState {
    private val state = androidx.compose.runtime.mutableStateOf("Cairo")
    var name: String
        get() = state.value
        set(v) { state.value = v }
    fun family(): FontFamily = TomaFontFamilies[name] ?: Cairo
}

// Font sizes directly matched from tsmym-twm-jnby.html CSS variables
fun tomaTypography(family: FontFamily = Cairo): Typography = Typography(
    displaySmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 42.sp,
        color = TomaText
    ),
    headlineLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 40.sp,
        color = TomaText
    ),
    headlineSmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 30.sp,
        color = TomaText
    ),
    titleLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        fontFeatureSettings = "tnum",
        color = TomaText
    ),
    titleMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        color = TomaText
    ),
    bodyLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 24.sp,
        color = TomaText
    ),
    bodyMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = TomaTextSoft
    ),
    bodySmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = TomaTextSoft
    ),
    labelLarge = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.Bold,
        fontSize = 17.sp,
        lineHeight = 22.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = TomaTextSoft
    ),
    labelSmall = TextStyle(
        fontFamily = family,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = TomaTextSoft
    )
)

val TomaTypography = tomaTypography()
