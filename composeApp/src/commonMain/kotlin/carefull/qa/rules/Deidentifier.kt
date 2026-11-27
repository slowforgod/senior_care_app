package carefull.qa.rules

/**
 * S9 (spec §5.5): rule-based replacement of identifiers in the text sent to the LLM. Not full anonymisation.
 * Disease names are never touched, and the user's registered conditions are not an input here at all, so they
 * cannot end up in the request (2026-11-25 decision, spec §14-11).
 *
 * Order matters: e-mail → resident number → phone → dates → hospitals → places → names, so a longer identifier is
 * replaced before a shorter rule can cut into it.
 */
class Deidentifier(rules: DeidentifyRules) {
    private val surnames = rules.surnames.sortedByDescending { it.length }.joinToString("|")
    private val titles = rules.titles.sortedByDescending { it.length }.joinToString("|")
    private val notNames = rules.notNames
    private val genericHospitals = rules.genericHospitals
    private val notPlaces = rules.notPlaces

    private val email = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val residentNumber = Regex("(?<!\\d)\\d{6}\\s?-?\\s?[1-8]\\d{6}(?!\\d)")
    private val phone = Regex("(?<!\\d)0\\d{1,2}[-.\\s]?\\d{3,4}[-.\\s]?\\d{4}(?!\\d)")
    private val dates = listOf(
        Regex("(?<!\\d)(?:19|20)\\d{2}\\s?[./-]\\s?\\d{1,2}\\s?[./-]\\s?\\d{1,2}(?!\\d)\\.?"),
        Regex("(?:(?:19|20)?\\d{2}년\\s?)?\\d{1,2}월\\s?\\d{1,2}일"),
        Regex("(?:19|20)\\d{2}년\\s?\\d{1,2}월"),
    )
    private val hospital = Regex("([가-힣A-Za-z0-9]{1,15})(병원|의원|의료원|보건소|약국|클리닉)")
    private val cityDistrict = Regex(
        "[가-힣]{1,6}(?:특별자치시|특별자치도|특별시|광역시|시|도)\\s[가-힣]{1,6}(?:구|군|시)(?=[\\s,.?!]|$|에|의)",
    )
    private val road = Regex("[가-힣0-9]{1,10}(?:로|길)\\s?\\d{1,4}(?:-\\d{1,4})?(?=[\\s,.?!]|$|번지|에|의)")
    private val apartmentUnit = Regex("\\d{1,4}동\\s?\\d{1,4}호")
    private val apartment = Regex("[가-힣A-Za-z0-9]{2,12}아파트")
    private val neighbourhood = Regex("(^|[^가-힣])([가-힣]{1,5}(?:동|읍))(?=에|\\s?(?:쪽|근처|사는|살아|주민))")
    private val nameWithTitle = Regex("(^|[^가-힣])($surnames)([가-힣]{0,2})\\s?($titles)")
    private val nameWithHonorific = Regex("(^|[^가-힣])($surnames)([가-힣]{1,2})\\s?(씨|님)")
    // "김 씨가", "박씨네" but not "이 씨앗": 씨 must end the word or take a particle.
    private val surnameWithSi = Regex("(^|[^가-힣])($surnames)\\s?씨(?=$|[^가-힣]|[가는이을를도의께네한와랑])")

    fun deidentify(text: String): DeidentifiedText {
        var s = nfc(text)
        s = email.replace(s, EMAIL)
        s = residentNumber.replace(s, RESIDENT)
        s = phone.replace(s, PHONE)
        for (d in dates) s = d.replace(s, DATE)
        s = hospital.replace(s) { m ->
            val prefix = m.groupValues[1]
            if (prefix.length < 2 || prefix in genericHospitals) m.value else HOSPITAL
        }
        s = cityDistrict.replace(s, PLACE)
        s = road.replace(s, PLACE)
        s = apartmentUnit.replace(s, PLACE)
        s = apartment.replace(s, PLACE)
        s = neighbourhood.replace(s) { m ->
            val word = m.groupValues[2]
            if (notPlaces.any { word.endsWith(it) }) m.value else m.groupValues[1] + PLACE
        }
        s = nameWithTitle.replace(s) { m ->
            val name = m.groupValues[2] + m.groupValues[3]
            if (name in notNames) m.value else "${m.groupValues[1]}$NAME ${m.groupValues[4]}"
        }
        s = nameWithHonorific.replace(s) { m ->
            val name = m.groupValues[2] + m.groupValues[3]
            if (name in notNames) m.value else m.groupValues[1] + NAME
        }
        s = surnameWithSi.replace(s) { m -> m.groupValues[1] + NAME }
        return DeidentifiedText(s)
    }

    fun deidentify(history: List<HistoryTurn>): DeidentifiedHistory = DeidentifiedHistory(
        history.map { turn -> HistoryTurn(deidentify(turn.question).text, turn.answerSentences.map { deidentify(it).text }) },
    )

    companion object {
        const val EMAIL = "[이메일]"
        const val RESIDENT = "[주민번호]"
        const val PHONE = "[전화번호]"
        const val DATE = "[날짜]"
        const val HOSPITAL = "[병원]"
        const val PLACE = "[장소]"
        const val NAME = "[이름]"
    }
}
