package com.questhorror.engine

import com.questhorror.model.MechanicData
import com.questhorror.model.QuestPoint
import kotlin.math.abs
import kotlin.random.Random

/**
 * Механики пакета 2.1.0: честные офлайн-проверки без тяжёлых моделей.
 *
 * - Фото-доказательство: яркость/контраст кадра и свежесть снимка
 *   (объект на фото офлайн без модели не распознаём — и не притворяемся).
 * - Фото с подменой: приложение само накладывает деталь на снимок игрока.
 * - QR-карточка: настоящий QR (ZXing) + код цифрами как запасной ввод.
 * - Стук-ритм: паузы между ударами по микрофону/акселерометру.
 * - Фонарик-код: вспышка моргает цифрами, датчик темноты подтверждает ночь.
 * - Компас: азимут к точке, стрелка иногда врёт (режиссёр решает когда).
 * - Голос наоборот: запись разворачивается и понижается, игрок повторяет.
 * - Ложное сообщение: с реальной фразой, которую игрок говорил раньше.
 */
object MechanicsBank {

    // ---------- Стук и ритм ----------
    fun knockPattern(random: Random): List<Long> {
        val beats = random.nextInt(3, 6)
        return List(beats - 1) { listOf(350L, 700L, 1100L).random(random) }
    }

    /** Совпал ли ритм игрока с заданным (допуск ±45% на паузу, темп свободный). */
    fun matchKnockRhythm(expectedGaps: List<Long>, actualGaps: List<Long>): Boolean {
        if (expectedGaps.isEmpty() || actualGaps.size != expectedGaps.size) return false
        // Нормализуем темп: сравниваем пропорции пауз, а не абсолютные мс.
        val expTotal = expectedGaps.sum().toDouble().coerceAtLeast(1.0)
        val actTotal = actualGaps.sum().toDouble().coerceAtLeast(1.0)
        return expectedGaps.indices.all { i ->
            val e = expectedGaps[i] / expTotal
            val a = actualGaps[i] / actTotal
            abs(e - a) <= 0.45 * e.coerceAtLeast(0.15)
        }
    }

    // ---------- Фонарик-код ----------
    fun flashCode(random: Random): String = (1..3).joinToString("") { random.nextInt(1, 6).toString() }

    /** Моргание вспышки по цифрам кода: пары (включена, длительность мс). */
    fun flashSequence(code: String): List<Pair<Boolean, Long>> {
        val out = mutableListOf<Pair<Boolean, Long>>()
        code.filter { it.isDigit() }.forEachIndexed { idx, ch ->
            if (idx > 0) out += false to 700L
            repeat(ch.digitToInt()) { i ->
                if (i > 0) out += false to 280L
                out += true to 320L
            }
        }
        out += false to 1L
        return out
    }

    // ---------- Компас ----------
    /** Отклонение стрелки от цели с учётом лжи режиссёра, градусы -180..180. */
    fun compassErrorDeg(currentAzimuth: Float, targetBearing: Int, lies: Boolean, lieOffsetDeg: Int = 140): Float {
        val effectiveTarget = if (lies) (targetBearing + lieOffsetDeg) % 360 else targetBearing
        var diff = (effectiveTarget - currentAzimuth) % 360f
        if (diff > 180f) diff -= 360f
        if (diff < -180f) diff += 360f
        return diff
    }

    fun compassReached(currentAzimuth: Float, targetBearing: Int, lies: Boolean): Boolean =
        abs(compassErrorDeg(currentAzimuth, targetBearing, lies)) <= 18f

    // ---------- Фото ----------
    /** Классификация кадра по средней яркости 0..1. */
    fun classifyBrightness(avgLuma: Float): String = when {
        avgLuma < 0.18f -> "dark"
        avgLuma > 0.55f -> "bright"
        else -> "any"
    }

    fun photoProofOk(expectedBrightness: String, avgLuma: Float, photoAgeSec: Long): Boolean {
        if (photoAgeSec > 180) return false // снимок должен быть свежим, из этой партии
        if (expectedBrightness == "any") return true
        return classifyBrightness(avgLuma) == expectedBrightness
    }

    val swapOptions: List<Pair<String, List<String>>> = listOf(
        "лишняя тень у стены" to listOf("тень", "силуэт", "лишний человек", "фигура"),
        "надпись на стене" to listOf("надпись", "слово", "текст", "буквы"),
        "открытая дверь" to listOf("дверь открыта", "дверь", "открылась"),
        "свеча на полу" to listOf("свеча", "огонь", "пламя"),
        "лицо в углу" to listOf("лицо", "глаза", "кто-то смотрит")
    )

    // ---------- Голос наоборот ----------
    val reversePhrases = listOf(
        "я уже здесь", "не открывай дверь", "ты меня слышишь",
        "мы не одни", "она стоит за тобой", "вернись к телефону"
    )

    /** Проверка повтора: игрок должен назвать фразу, которую услышал наоборот. */
    fun matchReverse(spoken: String, phrase: String): AnswerMatcher.Result =
        PhraseInterpreter.matchMeaning(spoken, listOf(phrase), phrase.split(' ').filter { it.length > 3 })

    // ---------- Сборка данных сцен ----------
    fun buildData(type: com.questhorror.model.TaskType, point: QuestPoint, random: Random): MechanicData =
        when (type) {
            com.questhorror.model.TaskType.KNOCK_RHYTHM ->
                MechanicData(knockGapsMs = knockPattern(random))
            com.questhorror.model.TaskType.FLASH_CODE ->
                MechanicData(code = flashCode(random))
            com.questhorror.model.TaskType.QR_HUNT ->
                MechanicData(code = (1000 + random.nextInt(9000)).toString())
            com.questhorror.model.TaskType.PHOTO_PROOF ->
                MechanicData(photoBrightness = if (point.safeInDark) "dark" else "any")
            com.questhorror.model.TaskType.PHOTO_SWAP -> {
                val (what, expected) = swapOptions.random(random)
                MechanicData(swapWhat = what, swapExpected = expected)
            }
            com.questhorror.model.TaskType.COMPASS ->
                MechanicData(
                    compassBearingDeg = random.nextInt(0, 360),
                    compassLies = random.nextInt(3) == 0
                )
            com.questhorror.model.TaskType.REVERSE_VOICE ->
                MechanicData(reversePhrase = reversePhrases.random(random))
            com.questhorror.model.TaskType.FAKE_MESSAGE ->
                MechanicData(fakeSender = "Неизвестный")
            com.questhorror.model.TaskType.DIAL_CODE ->
                MechanicData(code = (100 + random.nextInt(900)).toString())
            com.questhorror.model.TaskType.PHANTOM_GALLERY ->
                MechanicData(
                    code = (10 + random.nextInt(90)).toString(),
                    galleryClue = "На последнем фото в галерее — эта же комната. И вы в ней. Снимок сделан минуту назад.",
                    galleryScareIndex = random.nextInt(6)
                )
            else -> MechanicData()
        }

    /** Промпт сцены механики (связка с точкой квартиры). */
    fun promptFor(type: com.questhorror.model.TaskType, point: QuestPoint, data: MechanicData, playerName: String): String =
        when (type) {
            com.questhorror.model.TaskType.PHOTO_PROOF ->
                "Дойдите до «${point.room}» и сфотографируйте ${point.place} прямо из приложения. Мне нужно доказательство, что вы там были."
            com.questhorror.model.TaskType.PHOTO_SWAP ->
                "Сфотографируйте «${point.room}» из приложения. Потом посмотрите на снимок внимательно: что-то на нём изменится."
            com.questhorror.model.TaskType.MIRROR ->
                "$playerName, возьми телефон и посмотри в «зеркало» на экране. Не отводи взгляд, пока я не скажу."
            com.questhorror.model.TaskType.QR_HUNT ->
                "В «${point.room}» спрятана код-карточка. Отсканируйте её камерой приложения или назовите код вслух."
            com.questhorror.model.TaskType.KNOCK_RHYTHM ->
                "Слушайте: я простучу ритм. Повторите его стуком по столу рядом с телефоном — точно так же."
            com.questhorror.model.TaskType.FLASH_CODE ->
                "Выключите свет. Мой фонарик проморгает код цифрами. Сосчитайте вспышки и назовите код вслух."
            com.questhorror.model.TaskType.COMPASS ->
                "Возьмите телефон в руки. Стрелка на экране покажет, куда идти. Идите, пока она не встанет ровно, — и скажите «здесь»."
            com.questhorror.model.TaskType.REVERSE_VOICE ->
                "Я скажу фразу наоборот. Слушайте и повторите её правильно, вслух."
                        com.questhorror.model.TaskType.FAKE_MESSAGE ->
                "Вам пришло сообщение. Прочитайте его на экране — и скажите вслух, кто мог это написать."
            com.questhorror.model.TaskType.DIAL_CODE ->
                "В «${point.room}» спрятаны три цифры. Угадайте их по подсказкам квартиры — и наберите номер прямо в этом телефоне."
            com.questhorror.model.TaskType.PHANTOM_GALLERY ->
                "Откройте галерею этого телефона. Такой галереи у владельца не было. Найдите фото, которого не должно существовать, — в нём разгадка." 
            else -> ""
        }

    /** Ограничение времени сцены механики, секунды (таймер виден на экране). */
    fun timeLimitFor(type: com.questhorror.model.TaskType): Int = when (type) {
        com.questhorror.model.TaskType.PHOTO_PROOF,
        com.questhorror.model.TaskType.QR_HUNT,
        com.questhorror.model.TaskType.COMPASS -> 180
        com.questhorror.model.TaskType.PHOTO_SWAP,
        com.questhorror.model.TaskType.FLASH_CODE -> 150
        com.questhorror.model.TaskType.MIRROR,
        com.questhorror.model.TaskType.KNOCK_RHYTHM,
        com.questhorror.model.TaskType.REVERSE_VOICE,
        com.questhorror.model.TaskType.FAKE_MESSAGE -> 120
        else -> 0
    }
}
