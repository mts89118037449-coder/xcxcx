package com.questhorror.engine

import com.questhorror.model.BlitzQuestion
import com.questhorror.model.EarpieceSecretData
import com.questhorror.model.IncomingCallData
import com.questhorror.model.PinCrackData
import com.questhorror.model.SensorTrialData
import com.questhorror.model.SensorTrialKind
import kotlin.random.Random

/**
 * Банки живого интерактива ОС «найденного телефона»:
 *  - 12 входящих звонков (INCOMING_CALL);
 *  - 10 тайных шёпотов в разговорный динамик (EARPIECE_SECRET);
 *  - 8 наборов блиц-допроса с детектором пауз (BLITZ_INTERROGATION);
 *  - генератор уникальных 4-значных PIN-кодов (PIN_CRACK);
 *  - генератор испытаний датчиками (SENSOR_TRIAL).
 */
object PhoneInteractionBank {

    val calls: List<IncomingCallData> = listOf(
        IncomingCallData(
            id = "call_own_number",
            callerName = "СВОЙ НОМЕР",
            callerSub = "Входящий с этого же устройства · 03:13",
            acceptWhisper = "Не дышите… Вы сами себе звоните. Чтобы я поверила, что вы ещё здесь — назовите цвет ночи.",
            acceptQuestion = "Какой цвет у темноты? Назови одно слово.",
            acceptExpected = listOf("черный", "черное", "темный"),
            acceptNear = listOf("темнота", "ночь", "серый"),
            acceptCorrectLine = "Линия прервалась. Но теперь ваш номер сохранён внутри квартиры.",
            rejectReaction = "Вы сбросили собственный звонок. На автоответчике остался лишь стук."
        ),
        IncomingCallData(
            id = "call_downstairs",
            callerName = "КВАРТИРА СНИЗУ",
            callerSub = "Домашняя линия · помехи",
            acceptWhisper = "Алло… Вы снова ходите прямо над моей кроватью. Скажите только одно: у вас точно все спят или вы играете?",
            acceptQuestion = "Скажи честно вслух: «спим» или «играем».",
            acceptExpected = listOf("играем", "игра", "не спим"),
            acceptNear = listOf("спим", "тихо", "молчим"),
            acceptCorrectLine = "Понятно… Тогда не выключайте экран. Он слышит ваши шаги.",
            rejectReaction = "Вы сбросили соседа. Снизу тихо постучали по трубе."
        ),
        IncomingCallData(
            id = "call_elevator",
            callerName = "ДИСПЕТЧЕР ЛИФТА",
            callerSub = "Аварийная связь · шахта",
            acceptWhisper = "Кто нажал кнопку вызова между этажами? Двери открыты, но в кабине пусто. Назовите слово «пусто», чтобы я закрыл вызов.",
            acceptQuestion = "Повтори контрольное слово из трубки.",
            acceptExpected = listOf("пусто", "пустой", "никого"),
            acceptNear = listOf("лифт", "кабина", "закрыть"),
            acceptCorrectLine = "Вызов закрыт… Но трос всё ещё дрожит.",
            rejectReaction = "Вы отказались отвечать диспетчеру. Лампочка вызова осталась гореть."
        ),
        IncomingCallData(
            id = "call_prev_tenant",
            callerName = "ПРОШЛЫЙ ЖИЛЕЦ",
            callerSub = "Без SIM · архивный контакт",
            acceptWhisper = "Я забыл предупредить: не проверяйте то, что стоит у входной двери. Назовите слово «дверь», если слышите меня.",
            acceptQuestion = "О чём предупредил прошлый жилец?",
            acceptExpected = listOf("дверь", "двери", "порог"),
            acceptNear = listOf("замок", "ключ", "выход"),
            acceptCorrectLine = "Хорошо… Теперь вы знаете, откуда она приходит.",
            rejectReaction = "Вы сбросили бывшего жильца. Зря — он хотел предупредить."
        ),
        IncomingCallData(
            id = "call_unknown_0313",
            callerName = "НЕИЗВЕСТНЫЙ · 03:13",
            callerSub = "Скрытый канал",
            acceptWhisper = "Я знаю, что вы выключили верхний свет. Если хотите дойти до утра — произнесите слово «свет».",
            acceptQuestion = "Какое слово попросил назвать неизвестный?",
            acceptExpected = listOf("свет", "рассвет", "утро"),
            acceptNear = listOf("темнота", "лампа", "огонь"),
            acceptCorrectLine = "Принято. Но зажжётся он не скоро.",
            rejectReaction = "Неизвестный повесил трубку первым. В комнате похолодало."
        ),
        IncomingCallData(
            id = "call_security",
            callerName = "ОХРАНА ПОДЪЕЗДА",
            callerSub = "Камера №3 · запись",
            acceptWhisper = "У нас сработал датчик движения на вашей площадке. Скажите «закрыто», если дверь на замке.",
            acceptQuestion = "Подтвердите состояние двери словом из инструкции.",
            acceptExpected = listOf("закрыто", "заперто", "закрыта"),
            acceptNear = listOf("да", "дверь", "замок"),
            acceptCorrectLine = "Охрана записала подтверждение. Но тень с камеры не ушла.",
            rejectReaction = "Охрана оставила тревогу активной."
        ),
        IncomingCallData(
            id = "call_courier",
            callerName = "НОЧНОЙ КУРЬЕР",
            callerSub = "Заказ #404 · ожидает",
            acceptWhisper = "Я оставил пакет ровно у коврика. Назовите слово «пакет», чтобы я ушёл.",
            acceptQuestion = "Что курьер якобы оставил у двери?",
            acceptExpected = listOf("пакет", "посылка", "заказ"),
            acceptNear = listOf("дверь", "коврик", "коробка"),
            acceptCorrectLine = "Я ушёл. Но не открывайте дверь до утра.",
            rejectReaction = "Заказ перешёл в статус «Ожидает внутри»."
        ),
        IncomingCallData(
            id = "call_locksmith",
            callerName = "МАСТЕР ПО ЗАМКАМ",
            callerSub = "Сервис · дубликаты",
            acceptWhisper = "Ваш второй ключ готов — кому мне его отдать? Скажите «никому»!",
            acceptQuestion = "Кому разрешить забрать дубликат?",
            acceptExpected = listOf("никому", "никто", "нельзя"),
            acceptNear = listOf("себе", "мне", "нет"),
            acceptCorrectLine = "Хорошо… Надеюсь, он не врёт, что забирал его вчера.",
            rejectReaction = "Мастер оставил пометку: «Отдать первому, кто постучит»."
        ),
        IncomingCallData(
            id = "call_neighbor_44",
            callerName = "СОСЕДКА ИЗ 44-Й",
            callerSub = "Местный номер · шёпот",
            acceptWhisper = "Не открывайте никому, даже если назовут ваши имена. Скажите «понятно», если услышали.",
            acceptQuestion = "Подтвердите предупреждение соседки.",
            acceptExpected = listOf("понятно", "поняли", "ясно", "принято"),
            acceptNear = listOf("хорошо", "слышу", "знаю"),
            acceptCorrectLine = "Спасибо. Держитесь вместе до рассвета.",
            rejectReaction = "Линия оборвалась коротким хрипом."
        ),
        IncomingCallData(
            id = "call_voicemail",
            callerName = "АВТООТВЕТЧИК",
            callerSub = "1 новое сообщение",
            acceptWhisper = "Запись от вчерашней ночи: «Если вы снова слышите мой голос — проверьте, все ли на месте. Код тишины: зеркало».",
            acceptQuestion = "Какое слово прозвучало как код тишины?",
            acceptExpected = listOf("зеркало", "отражение"),
            acceptNear = listOf("тишина", "стекло", "код"),
            acceptCorrectLine = "Автоответчик удалил запись. Осталось только эхо.",
            rejectReaction = "Сообщение осталось непрочитанным — но статус сменился на «Прослушано»."
        ),
        IncomingCallData(
            id = "call_hidden",
            callerName = "СКРЫТЫЙ АБОНЕНТ",
            callerSub = "Номер засекречен",
            acceptWhisper = "Ты смелый, раз взял трубку. Назови цифру «три» — и узнаешь, сколько попыток осталось.",
            acceptQuestion = "Какую цифру потребовал абонент?",
            acceptExpected = listOf("три", "3"),
            acceptNear = listOf("два", "четыре", "один"),
            acceptCorrectLine = "Принято. Три шага до кульминации.",
            rejectReaction = "В трубке загудел низкий сигнал, будто кто-то стоит рядом."
        ),
        IncomingCallData(
            id = "call_owner",
            callerName = "ВЛАДЕЛЕЦ ТЕЛЕФОНА",
            callerSub = "Найти устройство · рядом",
            acceptWhisper = "Я вижу, что мой телефон включён. Положите его на стол и скажите слово «лежит».",
            acceptQuestion = "Подтвердите владельцу, что телефон на месте.",
            acceptExpected = listOf("лежит", "на столе", "на месте"),
            acceptNear = listOf("стол", "тут", "здесь"),
            acceptCorrectLine = "Хорошо. Тогда не трогайте его — я уже рядом.",
            rejectReaction = "Владелец активировал тихий маячок."
        )
    )

    val earpieceSecrets: List<EarpieceSecretData> = listOf(
        EarpieceSecretData(
            id = "ear_ash",
            secretInstruction = "Только для тебя. Секретное слово этой ночи — «пепел». Не показывай, что боишься. Скажи его вслух, когда я попрошу.",
            publicPromptAfter = "Тайный шёпот закончен. Теперь, пока все слушают, произнеси слово, которое я тебе доверила.",
            expectedAnswers = listOf("пепел", "зола"),
            nearAnswers = listOf("дым", "огонь"),
            correctLine = "Верно. Остальные — подумайте, почему я сказала это только одному.",
            wrongLine = "Нет… Ты перепутал тайное слово. Теперь все знают, что тебя проверили."
        ),
        EarpieceSecretData(
            id = "ear_threshold",
            secretInstruction = "Слушай внимательно. За тобой сейчас наблюдает дверь. Твой код безопасности — «порог». Произнеси его громко после сигнала.",
            publicPromptAfter = "Назови вслух свой код безопасности.",
            expectedAnswers = listOf("порог", "дверь"),
            nearAnswers = listOf("вход", "замок"),
            correctLine = "Код принят. Я запоминаю, кто умеет хранить шёпот.",
            wrongLine = "Не то слово. Ночью память подводит первой."
        ),
        EarpieceSecretData(
            id = "ear_north",
            secretInstruction = "Это только между нами. В этой квартире холод тянет со стороны слова «север». Повтори его для всех, когда я спрошу.",
            publicPromptAfter = "Скажи остальным, откуда потянул холод.",
            expectedAnswers = listOf("север", "севера"),
            nearAnswers = listOf("холод", "окно"),
            correctLine = "Верно. Остальные — присмотритесь к тому, кому я доверяю.",
            wrongLine = "Ошибка. Ты уже забыл, что я только что шепнула."
        ),
        EarpieceSecretData(
            id = "ear_clock",
            secretInstruction = "Шёпотом для тебя: истинное время этой комнаты — «полночь». Сохрани это и назови вслух, когда я разрешу.",
            publicPromptAfter = "Назови истинное время этой комнаты.",
            expectedAnswers = listOf("полночь", "двенадцать", "12"),
            nearAnswers = listOf("ночь", "время"),
            correctLine = "Да. Остальные слышали лишь ответ, но не причину.",
            wrongLine = "Нет. Это было другое слово."
        ),
        EarpieceSecretData(
            id = "ear_candle",
            secretInstruction = "Только тебе я открываю оберег этой ночи: слово «свеча». Не дай другим сбить тебя.",
            publicPromptAfter = "Произнеси вслух оберег, который я доверила тебе.",
            expectedAnswers = listOf("свеча", "свечка", "огонь"),
            nearAnswers = listOf("свет", "пламя"),
            correctLine = "Принято. Доверие к тебе выросло… на время.",
            wrongLine = "Нет. Кто-то подменил твой ответ."
        ),
        EarpieceSecretData(
            id = "ear_shadow",
            secretInstruction = "Тайная метка ночи — «тень». Если ошибёшься, подозрение падёт на тебя.",
            publicPromptAfter = "Озвучь свою тайную метку перед всеми.",
            expectedAnswers = listOf("тень", "силуэт"),
            nearAnswers = listOf("темнота", "ночь"),
            correctLine = "Точно. Теперь смотри, кто промолчал.",
            wrongLine = "Неверно. Метка ускользнула."
        ),
        EarpieceSecretData(
            id = "ear_mirror",
            secretInstruction = "Секретное место проверки — «зеркало». Скажи это вслух, но не смотри туда прямо сейчас.",
            publicPromptAfter = "Назови секретное место, которое я только что указала.",
            expectedAnswers = listOf("зеркало", "отражение"),
            nearAnswers = listOf("стекло", "окно"),
            correctLine = "Верно. Держи взгляд прямо на столе.",
            wrongLine = "Нет. Слушай внимательнее в следующий раз."
        ),
        EarpieceSecretData(
            id = "ear_silence",
            secretInstruction = "Единственное спасение на следующем акте — слово «тишина». Произнеси его прямо сейчас.",
            publicPromptAfter = "Назови вслух единственное спасение этой ночи.",
            expectedAnswers = listOf("тишина", "покой"),
            nearAnswers = listOf("пауза", "молчать"),
            correctLine = "Верно. Помни его до самого конца.",
            wrongLine = "Нет. Шёпот улетел мимо."
        ),
        EarpieceSecretData(
            id = "ear_key",
            secretInstruction = "Секрет прошлого жильца — слово «ключ». Не выдавай, что я говорила и о тебе тоже.",
            publicPromptAfter = "Поделись с группой одним словом из моего шёпота.",
            expectedAnswers = listOf("ключ", "ключи"),
            nearAnswers = listOf("замок", "дверь"),
            correctLine = "Принято. А вторую часть тайны оставь при себе.",
            wrongLine = "Ошибка. Ты перепутал главное слово."
        ),
        EarpieceSecretData(
            id = "ear_echo",
            secretInstruction = "Эта комната повторяет всё через слово «эхо». Назови его вслух.",
            publicPromptAfter = "Скажи, что я только что прошептала тебе.",
            expectedAnswers = listOf("эхо", "отголосок"),
            nearAnswers = listOf("голос", "звук"),
            correctLine = "Да… Но эхо не всегда возвращает твой голос.",
            wrongLine = "Нет. Ты забыл даже одно короткое слово."
        )
    )

    val blitzSets: List<Pair<String, List<BlitzQuestion>>> = listOf(
        "blitz_trust" to listOf(
            BlitzQuestion("Назови комнату, в которой тебе сейчас страшнее всего. Быстро!", "Решительно. Значит, там уже есть взгляд.", "Пауза… Значит, ты туда уже заходил."),
            BlitzQuestion("Кому из этой комнаты ты бы не отдал ключи? Отвечай без паузы!", "Честно. Я запомнила этот выбор.", "Ты замешкался… Боишься назвать имя?"),
            BlitzQuestion("Ты уверен, что вы закрыли входную дверь? Да или нет!", "Быстро. Проверим позже.", "Долгая пауза. Мне это не нравится.")
        ),
        "blitz_alibi" to listOf(
            BlitzQuestion("Сколько окон сейчас видно из комнаты? Быстро!", "Уверенно.", "Ты стал сомневаться в собственной квартире."),
            BlitzQuestion("Что ты слышал за стеной минуту назад? Одно слово!", "Принято.", "Молчание громче ответа."),
            BlitzQuestion("Ты соврал хотя бы раз за эту ночь? Да или нет!", "Записала.", "Поймана пауза. Я так и думала.")
        ),
        "blitz_fear" to listOf(
            BlitzQuestion("Свет или темнота — отвечай мгновенно!", "Смелый выбор.", "Колебание выдаёт страх."),
            BlitzQuestion("Кто в этой комнате первым откроет дверь при стуке?", "Интересно…", "Ты слишком долго искал удобное имя."),
            BlitzQuestion("Какой предмет в прихожей тебя тревожит? Быстро!", "Запомнила.", "Секунды тикают — ты что-то скрываешь.")
        ),
        "blitz_memory" to listOf(
            BlitzQuestion("Какое время было на экране блокировки, когда вы его нашли? Быстро!", "Отличная память.", "Ты уже теряешь счёт времени."),
            BlitzQuestion("Кто вошёл в эту комнату последним?", "Хм… проверю.", "Заминка. Ты не уверен?"),
            BlitzQuestion("Назови первое слово, которое приходит в голову на звук стука!", "Резко и честно.", "Пауза длиннее обычного.")
        ),
        "blitz_suspect" to listOf(
            BlitzQuestion("Если среди вас есть лишний — кто это? Назови имя!", "Жестко.", "Молчишь? Значит, боишься ошибиться."),
            BlitzQuestion("Куда ты смотришь, когда слышишь скрип?", "Точно.", "Слишком долго думал."),
            BlitzQuestion("Готов ли ты остаться один в прихожей на десять секунд? Да или нет!", "Смело.", "Страх читается по паузе.")
        ),
        "blitz_phone" to listOf(
            BlitzQuestion("В каком углу лежало это устройство до начала игры? Быстро!", "Хорошо.", "Не помнишь? Проверь память."),
            BlitzQuestion("Отдал бы ты свой телефон соседу ночью? Да или нет!", "Разумно.", "Подозрительная пауза."),
            BlitzQuestion("Какое число от одного до девяти тебя пугает? Быстро!", "Зафиксировала.", "Медлишь — будто боишься цифры.")
        ),
        "blitz_door" to listOf(
            BlitzQuestion("Сколько оборотов замка обычно делают на ночь?", "Ясно.", "Думаешь слишком долго."),
            BlitzQuestion("Посмотришь ли ты в глазок, если постучат трижды? Да или нет!", "Записала.", "Колеблешься…"),
            BlitzQuestion("Какая комната ближе всех к выходу?", "Правильно.", "Ты путаешься в собственной квартире.")
        ),
        "blitz_finale" to listOf(
            BlitzQuestion("Веришь ли ты голосу этого телефона? Да или нет!", "Интересный ответ.", "Пауза сама ответила за тебя."),
            BlitzQuestion("Кого ты спасёшь первым, если погаснет всё? Имя!", "Запомнила.", "Трудно выбрать — понимаю."),
            BlitzQuestion("Эта ночь закончится хорошо? Да или нет!", "Оптимист… проверим.", "Вот и я так думаю.")
        )
    )

    private data class DigitClue(val digit: Int, val text: String)

    private val digitCluesPool: Map<Int, List<String>> = mapOf(
        0 to listOf("число сторон у круга", "сколько окон в глухой стене без проёмов"),
        1 to listOf("сколько лун светит в небе", "сколько главных входов в обычную квартиру"),
        2 to listOf("сколько стрелок на обычных часах без секундной", "сколько сторон у закрытой двери"),
        3 to listOf("первая цифра мистического часа 03:13", "сколько ударов в классическом тревожном стуке"),
        4 to listOf("сколько углов у обычной комнаты", "сколько ножек у стандартного стола"),
        5 to listOf("сколько пальцев на одной руке", "сколько дней в рабочей неделе"),
        6 to listOf("сколько граней у обычного кубика", "половина от двенадцати на циферблате"),
        7 to listOf("сколько дней в неделе", "число свечей из классической загадки о темноте"),
        8 to listOf("сколько нот в октаве, включая верхнюю", "два в третьей степени"),
        9 to listOf("самая большая однозначная цифра", "на один меньше десяти")
    )

    fun generatePinCrack(random: Random, actIndex: Int, usedIds: Set<String> = emptySet()): Pair<String, PinCrackData> {
        var code = ""
        var cid = ""
        repeat(40) {
            val d1 = random.nextInt(1, 10)
            val d2 = random.nextInt(0, 10)
            val d3 = random.nextInt(0, 10)
            val d4 = random.nextInt(1, 10)
            val candidate = "$d1$d2$d3$d4"
            val id = "pin_$candidate"
            if (id !in usedIds) {
                code = candidate
                cid = id
                return@repeat
            }
        }
        if (code.isEmpty()) {
            code = "${random.nextInt(1, 9)}${random.nextInt(1, 9)}${random.nextInt(1, 9)}${random.nextInt(1, 9)}"
            cid = "pin_${code}_${random.nextInt(1000)}"
        }
        val clues = code.mapIndexed { idx, ch ->
            val d = ch.digitToInt()
            val variants = digitCluesPool[d] ?: listOf("цифра $d")
            val text = variants.random(random)
            "${idx + 1}-я цифра: $text"
        }
        val titleLine = if (actIndex <= 1) {
            "Защита экрана взломана. Расшифруйте 4 цифры, чтобы открыть журнал прошлого владельца."
        } else {
            "Аварийная блокировка. Введите 4-значный код перехвата, чтобы вернуть контроль."
        }
        return cid to PinCrackData(
            code = code,
            clueLines = clues,
            unlockedLine = titleLine.substringBefore(".") + " — снята! Журнал открыт.",
            failedLine = "Защита дала сбой, и экран сам открылся с треском…"
        )
    }

    fun pickCall(random: Random = Random.Default, excludeIds: Set<String> = emptySet()): IncomingCallData =
        calls.filter { it.id !in excludeIds }.ifEmpty { calls }.random(random)

    fun pickEarpieceSecret(random: Random = Random.Default, excludeIds: Set<String> = emptySet()): EarpieceSecretData =
        earpieceSecrets.filter { it.id !in excludeIds }.ifEmpty { earpieceSecrets }.random(random)

    fun pickBlitz(random: Random = Random.Default, excludeIds: Set<String> = emptySet()): Pair<String, List<BlitzQuestion>> =
        blitzSets.filter { it.first !in excludeIds }.ifEmpty { blitzSets }.random(random)

    fun pickSensorTrial(
        random: Random = Random.Default,
        excludeIds: Set<String> = emptySet()
    ): Pair<String, SensorTrialData> {
        val all = listOf(
            "sensor_face_down" to SensorTrialData(
                kind = SensorTrialKind.FACE_DOWN,
                durationSec = 10,
                instruction = "Переверните телефон экраном вниз на стол и не подглядывайте десять секунд. Я проверю по датчику.",
                successLine = "Удивительно… Никто не подглянул. Дыхание за стеной отступило.",
                failLine = "Вы подняли экран раньше времени! Я же просила не смотреть."
            ),
            "sensor_darkness" to SensorTrialData(
                kind = SensorTrialKind.DARKNESS_CHECK,
                durationSec = 10,
                instruction = "Испытание абсолютной темнотой. Не включайте свет и фонарики десять секунд — датчик освещённости следит за комнатой.",
                successLine = "Темнота выдержана. Вы научились ей не бояться.",
                failLine = "Зафиксирован свет! Кто-то не выдержал и зажёг лампу."
            ),
            "sensor_light_reveal" to SensorTrialData(
                kind = SensorTrialKind.LIGHT_REVEAL,
                durationSec = 20,
                instruction = "Скрытая строка на экране проявляется только от тепла света. На две секунды посветите на верхний край телефона.",
                revealedText = "КЛЮЧ УЛИКИ: «ТРЕТИЙ СТУК БЫЛ ИЗНУТРИ»",
                successLine = "Свет проявил скрытую строку. Запомните её до финала.",
                failLine = "Света не хватило, но строка проступила сама бледным силуэтом."
            ),
            "sensor_still_table" to SensorTrialData(
                kind = SensorTrialKind.STILL_TABLE,
                durationSec = 10,
                instruction = "Отойдите на полшага и не касайтесь стола десять секунд. Датчик движения поймает любую дрожь.",
                successLine = "Телефон не шелохнулся. Как и то, что стоит у двери.",
                failLine = "Я почувствовала толчок! Кто-то задел стол."
            )
        )
        val pool = all.filter { it.first !in excludeIds }.ifEmpty { all }
        return pool.random(random)
    }
}
