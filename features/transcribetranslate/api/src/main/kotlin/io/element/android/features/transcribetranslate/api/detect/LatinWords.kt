/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.transcribetranslate.api.detect

/**
 * Fork (Matrix Chat, chagai.36): the word lists behind [LanguageDetector] for languages written in
 * Latin letters — each language's most common small words plus everyday chat words. A word that is
 * in several lists (German/Dutch "morgen", English/Italian "come") counts for each in equal parts,
 * so only words typical for ONE language decide. English and German are the longest lists on
 * purpose: they are what he reads, and missing one of their words would be the costly mistake.
 */
internal object LatinWords {
    /** Used in every language's chats: say nothing, and do not count as words. */
    val neutral: Set<String> = words(
        "ok okay oki okey ha haha hahaha hahahaha hehe hihi lol omg wow hmm hm mhm ah oh eh uh aha yo hey hi bro sorry super cool nice top " +
            "bye ciao tschau wtf btw pizza taxi whatsapp telegram signal matrix email mail internet online app link video foto photo info chat " +
            "google zoom jitsi instagram facebook youtube"
    )

    private val lists: Map<String, Set<String>> = mapOf(
        "en" to words(
            "the be to of and a in that have i it for not on with he as you do at this but his by from they we say her she or an will my one " +
                "all would there their what so up out if about who get which go me when make can like time no just him know take people into " +
                "year your good some could them see other than then now look only come its over think also back after use two how our work " +
                "first well way even new want because any these give day most us is are was were been has had did does am im dont cant thats " +
                "whats yeah yes hello thanks thank please really very much more too here where why today tomorrow tonight yesterday morning " +
                "evening night week still already maybe sure great right let lets need going coming got should something anything nothing " +
                "everything someone anyone never always again soon later before home call tell send sent message meet meeting talk little big " +
                "long last next few many those through down off under between both each own same while being doing having might must shall " +
                "may ever every since until without around another against during such better best love happy hope wait minute minutes hour " +
                "hours days weeks guys man pls thx yep nope t s m d ll re ve don didn doesn isn wasn won aren couldn wouldn shouldn haven " +
                "hasn ain gonna wanna gotta lemme kinda thing things stuff lot lots bit sorry fine alright cheers mate dude yours mine ours " +
                "theirs myself yourself here's there's said says told asked went gone came made done saw seen knew thought looking feel feels " +
                "felt keep kept leave left find found try tried trying ask help show start stop play run walk read write bring buy pay " +
                "money job house car food water phone number address place room city week weekend month friend friends family guy girl kid " +
                "kids anyone everyone nobody somewhere nowhere almost enough quite rather actually probably definitely though although either " +
                "neither whether were we're i'm you're it's that's let's free busy late early ready done yet ago away together alone old " +
                "young small large high low hot cold easy hard true false wrong different important possible second third three four five six " +
                "seven eight nine ten hundred thousand once twice birthday congratulations welcome problem question answer idea plan"
        ),
        "de" to words(
            "der die das und ist nicht ich du er sie es wir ihr ein eine einen einem einer eines zu den dem des mit sich auf für von im in an " +
                "auch als wie bei oder aber nach noch nur so wenn dann da doch schon mal was wer wo wann warum wieso kann kannst können könnte " +
                "könntest muss musst müssen soll sollte will willst wollen möchte möchtest habe hab hast hat haben habt hatte hatten bin bist " +
                "sind seid war waren warst wird wirst werde werden wurde mir mich dir dich uns euch ihm ihn ihnen mein meine meinen meiner " +
                "dein deine deinen sein seine unser unsere euer eure kein keine keinen ja nein nee bitte danke gut gute guten gutes heute " +
                "morgen gestern abend nacht jetzt gleich später bald immer nie wieder sehr viel viele mehr weniger alle alles etwas nichts " +
                "jemand niemand hier dort man zum zur vom ins am um über unter vor durch ohne gegen bis seit weil dass ob denn also halt eben " +
                "eigentlich vielleicht gerne gern genau klar schön toll leider zeit tag tage woche wochen uhr geht gehen gehe gehst komme " +
                "kommst kommt kommen mache machst macht machen sehen sehe siehst sieht weiß weiss weißt wissen sagen sagt sage gibt geben gebe " +
                "lg vg mfg hallo tschüss tschüs grüsse grüße gruss gruß liebe lieber liebes wäre wären hätte hätten diese dieser dieses diesen " +
                "zusammen kurz frage fragen merci oder natürlich sicher wirklich schade lust frei fertig spät früh neu neue alt alte klein " +
                "groß gross lang ganz paar bisschen ziemlich immer noch nochmal mal eins zwei drei vier fünf sechs sieben acht neun zehn " +
                "heisst heißt heisse heiße wohne wohnst arbeit arbeite arbeiten essen trinken schlafen spielen kaufen brauchen brauche " +
                "brauchst braucht finde findest findet glaube glaubst denke denkst meinst meine weisst passt melde meld sag schau schreib " +
                "schreibe schreibst ruf rufe anrufen treffen treffe wochenende montag dienstag mittwoch donnerstag freitag samstag sonntag " +
                "januar februar märz monat jahr jahre geburtstag glückwunsch herzlichen alles gute besserung entschuldigung tut leid kein " +
                "problem wegen während zwischen neben hinter oben unten drin draussen draußen daheim zuhause hause unterwegs bisher sonst " +
                "trotzdem deshalb darum damit dafür dazu davon dabei daran darauf darüber worüber wofür irgendwie irgendwann irgendwo nix " +
                "nen ne bissl gell gäll oder zäme grüezi plan idee"
        ),
        "fr" to words(
            "le la les un une des du de et est en que qui dans pour pas ne ce cette ces il elle ils elles on nous vous je tu me te se y à au " +
                "aux avec sur par plus mais ou où donc car si comme tout tous toute toutes très bien bon bonne oui non merci bonjour bonsoir " +
                "salut suis es sommes êtes sont ai as a avons avez ont était été être avoir fait faire fais vais vas va allons allez vont peux " +
                "peut pouvez veux veut voulez dois doit faut quoi quand comment pourquoi quel quelle ça cela c j l d n qu s m t mon ma mes ton " +
                "ta tes son sa ses notre votre leur leurs aussi encore déjà toujours jamais maintenant aujourd hui demain hier soir matin ici " +
                "là peu beaucoup trop rien quelque chose alors après avant chez sans entre viens vient venir voir dire dit parle temps jour " +
                "jours semaine heure heures moi toi lui eux mille bisous bises coucou désolé désolée pardon peut être puis parce plaît plait " +
                "ouais nan super génial dommage nuit journée bonne année mois ami amis maison travail besoin envie vrai faux petit petite " +
                "grand grande nouveau nouvelle autre autres même deux trois quatre cinq six sept huit neuf dix ont étais serai sera serait " +
                "aurai aura irai ira dois devons savoir sais sait pense penses crois croit aime aimes veux dire vu pris mis venu allé parti " +
                "arrive arrives attends attend regarde écoute appelle envoie reçu quelqu personne tard tôt bientôt vite ensemble seul prêt plan question idée problème"
        ),
        "it" to words(
            "il lo la i gli le un uno una di a da in con su per tra fra e è ed o ma se che chi non mi ti ci vi si lui lei noi voi loro io tu " +
                "mio mia tuo tua suo sua nostro questo questa questi quello quella sono sei siamo siete era ero ho hai ha abbiamo avete hanno " +
                "essere avere fare faccio fai fa facciamo vado vai va andiamo posso puoi può voglio vuoi vuole devo devi deve come dove quando " +
                "perché cosa quale quanto anche ancora già sempre mai ora adesso oggi domani ieri sera mattina notte qui qua lì là molto poco " +
                "tanto troppo più meno tutto tutti tutta niente nulla qualcosa bene buono buona buongiorno buonasera buonanotte grazie prego " +
                "sì no allora poi dopo prima però quindi così del della dei delle dello al alla ai alle allo dal dalla nel nella nei sul " +
                "sulla c l dell all nell sto stai sta stiamo vediamo sentiamo arrivo vengo vieni viene dai scusa scusami bello bella tempo " +
                "giorno giorni settimana ore casa mille domenica sabato lavoro amico amici amica altro altra stesso due tre quattro cinque " +
                "sette otto nove dieci stato stata fatto detto visto andato venuto preso so sai sa penso pensi credo dico dici dice parlo " +
                "parli chiamo chiami mando mandi aspetto aspetta guarda senti ascolta piace piacere vero certo forse magari subito presto " +
                "tardi insieme solo pronto pronta bisogno voglia nessuno qualcuno ogni anno mese auguri baci bacio abbraccio salve arrivederci idea problema"
        ),
        "es" to words(
            "el la los las un una unos unas de del a al en con por para y e o u pero si que quien no me te se nos lo le les yo tú tu él ella " +
                "nosotros ellos ellas usted ustedes mi mis su sus este esta esto estos ese esa eso soy eres es somos son estoy estás está " +
                "estamos están era fue he has ha hemos han ser estar tener tengo tienes tiene tenemos hacer hago haces hace voy vas va vamos " +
                "van puedo puedes puede quiero quieres quiere como cómo dónde donde cuando cuándo qué quién cuál porque también todavía ya " +
                "siempre nunca ahora hoy mañana ayer tarde noche aquí allí muy mucho mucha muchos poco más menos todo todos toda nada algo " +
                "bien bueno buena buenos buenas días gracias hola sí entonces luego después antes así vemos hay tiempo día semana casa vale " +
                "claro favor mil besos beso abrazo perdón perdona siento amigo amiga amigos trabajo otro otra mismo dos tres cuatro cinco seis " +
                "siete ocho nueve diez sido hecho dicho visto ido venido sé sabes sabe pienso piensas creo crees digo dices dice hablo hablas " +
                "llamo llamas mando espero espera mira oye escucha gusta verdad cierto quizás quizá pronto juntos solo listo lista nadie " +
                "alguien cada año mes felicidades cumpleaños adiós hasta desde sobre sin entre contra durante mientras aunque pues idea problema plan"
        ),
        "pt" to words(
            "o a os as um uma uns umas de do da dos das em no na nos nas com por para e ou mas se que quem não me te lhe eu tu ele ela nós " +
                "vocês você eles elas meu minha seu sua este esta isto isso esse essa sou és é somos são estou está estamos estão era foi " +
                "tenho tens tem temos têm ter ser estar fazer faço faz vou vais vai vamos vão posso pode quero quer como onde quando porque " +
                "quê qual também ainda já sempre nunca agora hoje amanhã ontem tarde noite aqui ali lá muito muita pouco mais menos tudo todos " +
                "nada algo bem bom boa obrigado obrigada olá oi sim então depois antes assim dia dias semana casa tempo ao à às pelo pela " +
                "beijos beijo abraço desculpa desculpe amigo amiga trabalho outro outra mesmo dois três quatro cinco seis sete oito nove dez " +
                "sido feito dito visto sei sabes sabe penso acho digo diz falo fala ligo mando espero olha ouve gosto gosta verdade certo " +
                "talvez logo cedo juntos só pronto ninguém alguém cada ano mês parabéns adeus até desde sobre sem entre contra durante " +
                "enquanto embora pois tá tô né pra pro num numa dele dela idea ideia problema"
        ),
        "nl" to words(
            "de het een en van ik je jij u hij zij ze wij we jullie dat die dit deze niet is zijn was waren ben bent heb hebt heeft hebben " +
                "had op in te voor met als maar om aan er nog ook dan naar bij uit zo wat wie waar wanneer waarom hoe kan kun kunt kunnen " +
                "moet moeten wil wilt willen zal zullen ga gaat gaan kom komt komen doe doet doen mijn jouw haar ons onze geen ja nee wel " +
                "goed goede heel veel meer al alles iets niets hier daar nu vandaag morgen gisteren avond nacht altijd nooit weer even graag " +
                "misschien dank bedankt alsjeblieft hallo hoi doei tot over door zonder of want omdat dus toch tijd dag dagen week uur me mij " +
                "jou hem hun leuk mooi lekker gezellig groetjes groeten welterusten goedemorgen goedenavond sorry weet weten zeg zegt zeggen " +
                "denk denkt zie ziet zien werk werken huis thuis vriend vrienden ander andere zelf twee drie vier vijf zes zeven acht negen " +
                "tien geweest gedaan gezegd gezien gegaan gekomen bel stuur wacht kijk luister echt zeker snel straks later samen alleen klaar " +
                "niemand iemand elke jaar maand gefeliciteerd verjaardag sinds tussen tegen tijdens terwijl hoewel nou hoor eens gewoon plan idee probleem"
        ),
        "tr" to words(
            "bir ve bu şu o da de mi mı mu mü için ile ama veya ya çok az daha en gibi kadar ne neden nasıl nerede kim hangi ben sen biz siz " +
                "onlar benim senin bizim var yok evet hayır değil şimdi bugün yarın dün akşam sabah gece burada orada her hep hiç sonra önce " +
                "tamam teşekkürler teşekkür ederim merhaba selam lütfen nasılsın iyiyim iyi güzel olarak olan oldu olur olacak yapıyorum " +
                "geliyorum gidiyorum istiyorum mısın misin musun müsün zaman gün hafta saat ev bana sana ona bize size beni seni onu bende " +
                "sende canım abi kanka inşallah görüşürüz hoşça kal günaydın geceler kolay gelsin nerdesin naber nasilsin tesekkurler " +
                "tesekkur simdi bugun yarin aksam icin cok degil hayir evde işte iş arkadaş bile ise çünkü yani belki artık hemen biraz " +
                "şey kendi diye değilim geldim gittim yaptım aldım oldum olsun lazım gerek istersen"
        ),
        "pl" to words(
            "i w z na do nie to że się jest są jak co ale czy tak o po za od dla przez ja ty on ona my wy oni mój moja twój ten ta te tego " +
                "tym być mam masz ma mamy macie mają jestem jesteś jesteśmy był była było będzie będę mogę możesz może chcę chcesz idę gdzie " +
                "kiedy dlaczego kto który bardzo dobrze dobry dobra dzień dziękuję dzięki proszę cześć teraz dzisiaj dziś jutro wczoraj " +
                "wieczór wieczorem rano tu tutaj tam już jeszcze zawsze nigdy wszystko nic coś tylko też więc bo albo lub potem przed czas " +
                "tydzień godzina dom mi ci mnie cię go jej jego ich nas was sobie tobie pan pani przepraszam hej siema pozdrawiam wiem wiesz " +
                "myślę robię robisz zrobić powiedz zobacz czekaj słuchaj lubię prawda pewnie chyba zaraz szybko razem sam gotowy nikt ktoś " +
                "każdy rok miesiąc dwa trzy cztery pięć jeśli żeby kiedyś nawet właśnie trochę dużo mało więcej dobranoc"
        ),
        "sv" to words(
            "och i att det som en ett är av för på med till den har de inte om jag du han hon vi ni mig dig sig min din sin var vad vem när " +
                "varför hur kan ska vill måste får gör går kommer hade varit vara ha så men eller också bara mycket lite mer alla allt något " +
                "inget här där nu idag imorgon igår kväll natt alltid aldrig igen kanske tack hej ja nej bra god efter före från utan över " +
                "under man tid dag vecka hem inte detta dessa mitt ditt vårt deras honom henne oss er dem vet tror tycker säger ser hör " +
                "ringer skickar väntar titta lyssna gillar sant säkert snart snabbt tillsammans själv klar ingen någon varje år månad två tre " +
                "fyra fem sex sju åtta nio tio grattis hejdå godnatt godmorgon förlåt eftersom medan fast"
        ),
        "da" to words(
            "og i at det som en et er af for på med til den har de ikke om jeg du han hun vi mig dig sig min din sin var hvad hvem hvornår " +
                "hvorfor hvordan kan skal vil må får gør går kommer havde været være have så men eller også bare meget lidt mere alle alt " +
                "noget intet her der nu idag imorgen igår aften nat altid aldrig igen måske tak hej ja nej godt god efter før fra uden over " +
                "under man tid dag uge hjem dette disse mit dit vores deres ham hende os jer dem ved tror synes siger ser hører ringer sender " +
                "venter kig lyt kan lide sandt sikkert snart hurtigt sammen selv klar ingen nogen hver år måned to tre fire fem seks syv otte " +
                "ni ti tillykke farvel godnat godmorgen undskyld fordi mens selvom jo lige"
        ),
        "ro" to words(
            "și si în in la de pe cu un o este e sunt nu da că ca să sa se ce cine unde când cand cum pentru din dar sau mai foarte bine bun " +
                "bună buna eu tu el ea noi voi ei ele meu mea tău lui am ai are avem aveți au fost fi vreau vrei pot poți merg azi mâine " +
                "maine ieri seara dimineața noapte aici acolo acum mereu niciodată tot toate nimic ceva mulțumesc multumesc mersi salut te mă " +
                "ma îmi imi îți timp zi săptămână casă știu stiu cred zic spune uite ascultă place adevărat sigur poate repede împreună " +
                "singur gata nimeni cineva fiecare an lună doi trei patru cinci șase șapte opt nouă zece pa scuze deci încă doar prea până " +
                "după înainte fără între"
        ),
    )

    private val index: Map<String, List<String>> = HashMap<String, MutableList<String>>().also { map ->
        lists.forEach { (lang, set) -> set.forEach { word -> map.getOrPut(word) { ArrayList(2) }.add(lang) } }
    }

    /** The languages whose list holds this (lower-case) word; null when none does. */
    fun languagesOf(word: String): List<String>? = index[word]

    /** Letters that hardly occur outside these languages. */
    val letters: Map<Char, List<String>> = mapOf(
        'ß' to listOf("de"),
        'ä' to listOf("de", "sv"),
        'ö' to listOf("de", "sv", "tr"),
        'ü' to listOf("de", "tr"),
        'ñ' to listOf("es"),
        '¿' to listOf("es"),
        '¡' to listOf("es"),
        'ã' to listOf("pt"),
        'õ' to listOf("pt"),
        'ç' to listOf("fr", "pt", "tr"),
        'œ' to listOf("fr"),
        'ê' to listOf("fr", "pt"),
        'è' to listOf("fr", "it"),
        'à' to listOf("fr", "it", "pt"),
        'ù' to listOf("fr", "it"),
        'ì' to listOf("it"),
        'ò' to listOf("it"),
        'ı' to listOf("tr"),
        'ğ' to listOf("tr"),
        'ş' to listOf("tr"),
        'ł' to listOf("pl"),
        'ą' to listOf("pl"),
        'ę' to listOf("pl"),
        'ż' to listOf("pl"),
        'ź' to listOf("pl"),
        'ć' to listOf("pl"),
        'ń' to listOf("pl"),
        'ś' to listOf("pl"),
        'å' to listOf("sv", "da"),
        'ø' to listOf("da"),
        'æ' to listOf("da"),
        'ă' to listOf("ro"),
        'ț' to listOf("ro"),
        'ș' to listOf("ro"),
        'î' to listOf("ro", "fr"),
        'ĳ' to listOf("nl"),
    )

    /** Word endings (for words of five letters or more that are in no list). First match wins. */
    val endings: List<Pair<String, List<String>>> = listOf(
        "zione" to listOf("it"),
        "zioni" to listOf("it"),
        "mente" to listOf("it", "es", "pt"),
        "ción" to listOf("es"),
        "ciones" to listOf("es"),
        "ando" to listOf("es", "it", "pt"),
        "iendo" to listOf("es"),
        "ção" to listOf("pt"),
        "ções" to listOf("pt"),
        "inho" to listOf("pt"),
        "inha" to listOf("pt"),
        "ement" to listOf("fr"),
        "eux" to listOf("fr"),
        "eau" to listOf("fr"),
        "ait" to listOf("fr"),
        "ais" to listOf("fr"),
        "ez" to listOf("fr"),
        "tion" to listOf("en", "fr"),
        "ight" to listOf("en"),
        "ness" to listOf("en"),
        "ing" to listOf("en"),
        "ould" to listOf("en"),
        "ungen" to listOf("de"),
        "ung" to listOf("de"),
        "lich" to listOf("de"),
        "keit" to listOf("de"),
        "heit" to listOf("de"),
        "isch" to listOf("de"),
        "chen" to listOf("de"),
        "lijk" to listOf("nl"),
        "heid" to listOf("nl"),
        "yorum" to listOf("tr"),
        "iyor" to listOf("tr"),
        "ları" to listOf("tr"),
        "leri" to listOf("tr"),
        "ować" to listOf("pl"),
        "iego" to listOf("pl"),
        "else" to listOf("da"),
    )

    private fun words(s: String): Set<String> = s.split(' ').filterTo(HashSet()) { it.isNotBlank() }
}
