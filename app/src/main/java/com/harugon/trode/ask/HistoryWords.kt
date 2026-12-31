package com.harugon.trode.ask

import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.ask.HistoryWord.Companion.containsWord
import com.harugon.trode.timeline.PlaceKind
import com.harugon.trode.timeline.PlaceKinds

/**
 * 質問によく出る施設の言い方の対応表（「歯医者」→ 名前に歯科・デンタルなどを含む医療の施設）
 *
 * 名前を自分で付けた場所には施設の種類がないことが多いので、名前と種類のどちらかで合えば拾う。
 * 表にない言葉は、そのまま名前・住所から探す（HistoryQuestionRules）。
 */
object HistoryWords {

    /**
     * @property pattern 質問の中の言い方
     * @property word 名前の条件（種類だけを決める言い方は null。例: 外食）
     * @property kind 場所の種類
     */
    class Noun(val pattern: Regex, val word: HistoryWord?, val kind: PlaceKind?)

    /** 先に書いたものほど優先する（長い言い方・細かい言い方を先に） */
    val nouns: List<Noun> = listOf(
        noun("歯医者さん|歯医者|歯科医院|歯科", "歯科", PlaceKind.MEDICAL, listOf("歯科", "歯医者", "デンタル", "dental"), "dentist"),
        noun("眼科|目医者", "眼科", PlaceKind.MEDICAL, listOf("眼科", "アイクリニック"), "ophthalm", "eye"),
        noun("皮膚科", "皮膚科", PlaceKind.MEDICAL, listOf("皮膚科", "皮フ科"), "dermatolog"),
        noun("動物病院|獣医", "動物病院", PlaceKind.MEDICAL, listOf("動物病院", "動物医", "動物診療", "動物クリニック", "動物総合病院", "どうぶつ病院", "ペットクリニック", "獣医"), "veterinar"),
        noun("病院|医者|クリニック|通院|医院", null, PlaceKind.MEDICAL),
        noun("薬局|薬屋|ドラッグストア", "薬局", null, listOf("薬局", "ドラッグ", "薬店", "ファーマシー"), "pharmacy", "drugstore", "drug_store", "chemist"),
        noun("美容院|美容室|ヘアサロン|床屋|理髪店|散髪|髪を切(?:った|り|る)?", "美容院", null, listOf("美容", "ヘア", "理容", "理髪", "床屋", "hair"), "hair", "barber", "beauty_salon"),
        noun("眼鏡屋|眼鏡|メガネ屋|メガネ|めがね", "眼鏡", null, listOf("眼鏡", "メガネ", "めがね", "jins", "zoff"), "optic", "eyewear"),
        noun("電気屋さん|電気屋|家電量販店|家電", "家電", null, listOf("電機", "カメラ", "デンキ", "エディオン", "ノジマ", "ジョーシン"), "electronics"),
        noun("スターバックス|スタバ", "スターバックス", null, listOf("スターバックス", "starbucks")),
        noun("マクドナルド|マクド|マック", "マクドナルド", null, listOf("マクドナルド", "mcdonald")),
        noun("ケンタッキー|ケンタ", "ケンタッキー", null, listOf("ケンタッキー", "kfc")),
        noun("ミスタードーナツ|ミスド", "ミスタードーナツ", null, listOf("ミスタードーナツ")),
        noun("モスバーガー|モス", "モスバーガー", null, listOf("モスバーガー")),
        noun("サイゼリヤ|サイゼリア|サイゼ", "サイゼリヤ", null, listOf("サイゼリヤ")),
        noun("吉野家|吉牛", "吉野家", null, listOf("吉野家")),
        noun("ファミリーマート|ファミマ", "ファミリーマート", null, listOf("ファミリーマート", "familymart")),
        noun("セブンイレブン|セブン-イレブン|セブン", "セブン-イレブン", null, listOf("セブンイレブン", "セブン-イレブン", "7-eleven")),
        noun("ドンキホーテ|ドン・キホーテ|ドンキ", "ドン・キホーテ", null, listOf("ドン・キホーテ", "ドンキ")),
        noun("喫茶店|喫茶|カフェ|コーヒー屋|コーヒー", "カフェ", PlaceKind.FOOD, listOf("カフェ", "喫茶", "珈琲", "コーヒー", "cafe", "coffee", "スターバックス", "ドトール", "タリーズ"), "cafe", "coffee", "tea_house"),
        noun("居酒屋|飲み屋|飲み会|バー", "居酒屋", PlaceKind.FOOD, listOf("居酒屋", "酒場", "バー", "bar"), "izakaya", "pub", "=bar", "/bar", "sake_bar", "wine_bar"),
        noun("ラーメン屋|ラーメン", "ラーメン", PlaceKind.FOOD, listOf("ラーメン", "らーめん", "拉麺", "中華そば", "麺屋"), "ramen"),
        noun("寿司屋|お寿司|寿司|回転寿司", "寿司", PlaceKind.FOOD, listOf("寿司", "鮨", "すし", "スシ"), "sushi"),
        noun("うどん屋|うどん", "うどん", PlaceKind.FOOD, listOf("うどん", "饂飩", "丸亀製麺"), "udon"),
        noun("そば屋|蕎麦屋|お蕎麦|蕎麦", "そば", PlaceKind.FOOD, listOf("そば", "蕎麦"), "soba"),
        noun("焼き肉|焼肉屋|焼肉", "焼肉", PlaceKind.FOOD, listOf("焼肉", "焼き肉", "カルビ", "牛角"), "yakiniku", "bbq", "barbecue"),
        noun("カレー屋|カレー", "カレー", PlaceKind.FOOD, listOf("カレー", "curry"), "curry", "indian"),
        noun("パン屋さん|パン屋|ベーカリー", "パン屋", PlaceKind.FOOD, listOf("パン", "ベーカリー", "bakery"), "bakery"),
        noun("ランチ|ディナー|昼食|夕食|朝食|モーニング|食べ(?=[たにて])|飲み(?=に)", null, PlaceKind.FOOD),
        noun("レストラン|飲食店|ご飯屋|ごはん屋|外食|食事|(?:ご飯|ごはん)(?=[をにのは]|食|$)", null, PlaceKind.FOOD),
        noun("コンビニエンスストア|コンビニ", "コンビニ", PlaceKind.SHOPPING, listOf("コンビニ", "セブンイレブン", "セブン-イレブン", "ファミリーマート", "ローソン", "ミニストップ", "デイリーヤマザキ", "ニューデイズ", "newdays", "セイコーマート"), "convenience"),
        noun("スーパーマーケット|スーパー(?!銭湯)", "スーパー", PlaceKind.SHOPPING, listOf("スーパー", "イオン", "ライフ", "西友", "マルエツ", "サミット", "イトーヨーカドー", "業務スーパー"), "supermarket", "grocery"),
        noun("本屋さん|本屋|書店", "本屋", PlaceKind.SHOPPING, listOf("書店", "本屋", "ブックス", "book"), "book"),
        noun("デパート|百貨店", "百貨店", PlaceKind.SHOPPING, listOf("百貨店", "デパート", "三越", "伊勢丹", "高島屋", "大丸"), "department_store"),
        noun("ショッピングモール|モール", "モール", PlaceKind.SHOPPING, listOf("モール", "ららぽーと", "アウトレット"), "mall", "shopping_center"),
        noun("買い物|買物|ショッピング|買(?:った|って|い)", null, PlaceKind.SHOPPING),
        noun("図書館", "図書館", PlaceKind.LEARNING, listOf("図書館", "library"), "library"),
        noun("保育園|幼稚園", "保育園・幼稚園", PlaceKind.LEARNING, listOf("保育園", "幼稚園", "こども園"), "kindergarten", "preschool", "nursery_school", "daycare", "childcare", "child_care"),
        noun("大学", "大学", PlaceKind.LEARNING, listOf("大学"), "university", "college"),
        noun("映画館|映画", "映画館", PlaceKind.OUTING, listOf("映画", "シネマ", "シアター", "cinema"), "cinema", "movie"),
        noun("美術館|博物館|ミュージアム", "美術館・博物館", PlaceKind.OUTING, listOf("美術館", "博物館", "ミュージアム", "museum"), "museum", "gallery"),
        noun("動物園", "動物園", PlaceKind.OUTING, listOf("動物園"), "zoo"),
        noun("水族館", "水族館", PlaceKind.OUTING, listOf("水族館", "アクアリウム"), "aquarium"),
        noun("公園", "公園", PlaceKind.OUTING, listOf("公園", "緑地", "park"), "park", "garden"),
        noun("神社|お参り|初詣", "神社", null, listOf("神社", "神宮", "大社", "天満宮", "八幡宮"), "shrine"),
        noun("お寺|寺院|寺", "寺", null, listOf("寺"), "temple", "buddhist_place"),
        noun("銭湯|温泉|スーパー銭湯|サウナ", "銭湯・温泉", null, listOf("温泉", "銭湯", "の湯", "サウナ", "スパ"), "bath_house", "=public_bath", "hot_spring", "onsen", "sauna", "=spa", "health_and_beauty_service/spa", "lifestyle_services/spa"),
        noun("カラオケ", "カラオケ", null, listOf("カラオケ", "ビッグエコー", "まねきねこ"), "karaoke"),
        noun("スポーツジム|ジム|筋トレ", "ジム", PlaceKind.SPORTS, listOf("ジム", "フィットネス", "gym", "エニタイム", "chocozap"), "gym", "fitness"),
        noun("プール|水泳", "プール", PlaceKind.SPORTS, listOf("プール", "スイミング"), "swimming", "pool"),
        noun("運動", null, PlaceKind.SPORTS),
        noun("ホテル|旅館|宿泊|宿|泊ま(?:った|り|る)", null, PlaceKind.LODGING),
        noun("観光|遊び(?=に)", null, PlaceKind.OUTING),
        noun("空港", "空港", PlaceKind.TRANSIT, listOf("空港", "airport"), "airport"),
        noun("駅(?=[にでへをのは]|$)", "駅", PlaceKind.TRANSIT, listOf("駅", "station"),
            // station だけだと、ガソリンスタンド（gas_station）や充電スタンドも合ってしまう
            "train_station", "rail_station", "metro_station", "subway_station", "tram_station", "=station", "openpoi:station", "wikipedia:station"),
        noun("ガソリンスタンド|ガソリン|給油", "ガソリンスタンド", null, listOf("ガソリン", "エネオス", "eneos", "出光", "apollostation", "コスモ石油"), "gas_station", "fuel_station", "fuel"),
        noun("市役所|区役所|役場|役所", "役所", PlaceKind.PUBLIC, listOf("市役所", "区役所", "役場", "役所"), "city_hall", "town_hall", "townhall", "government_department", "office=government"),
        noun("郵便局", "郵便局", PlaceKind.PUBLIC, listOf("郵便局"), "post_office"),
        noun("銀行", "銀行", PlaceKind.PUBLIC, listOf("銀行", "信用金庫"), "bank")
    )

    private fun noun(pattern: String, label: String?, kind: PlaceKind?, names: List<String> = emptyList(), vararg types: String): Noun =
        Noun(Regex(pattern), label?.let { HistoryWord(it, names, types.toList(), address = false) }, kind)

    /** 画面で入れた言葉の条件（対応表にある言い方なら、同じ意味の名前・種類もまとめて探す） */
    fun wordOf(text: String): HistoryWord {
        val input = HistoryWord.normalize(text).trim()
        return nouns.firstOrNull { it.word != null && it.pattern.matches(input) }?.word ?: HistoryWord(text.trim())
    }

    /**
     * 種類の条件に合うか
     *
     * 種類の分からない場所は、名前の言葉（「〇〇病院」「〇〇食堂」）で決める。
     * 自動取得した施設と違う名前を自分で付けた場所は、種類が隣の店のもののことがあるので、自分で付けた名前の言葉でも合うとみなす
     * （「〇〇歯科医院」と付けた場所に、隣のコンビニの種類が残っていても、歯医者で見つかる）。
     */
    fun matchesKind(place: PlaceEntity, kind: PlaceKind): Boolean {
        val known = PlaceKinds.searchKindOf(place)
        if (known == kind) return true
        if (place.effectiveCategory == PlaceEntity.CATEGORY_HOME || place.effectiveCategory == PlaceEntity.CATEGORY_WORK) return false
        val name = when {
            known == null -> listOfNotNull(place.name, place.poiName).joinToString(" ")
            PlaceKinds.isNamedApart(place) -> place.name.orEmpty()
            else -> return false
        }.ifBlank { return false }
        return kindNames[kind].orEmpty().any { name.containsWord(it) } ||
            nouns.any { it.kind == kind && it.word != null && it.word.matchesText(name) }
    }

    private val kindNames: Map<PlaceKind, List<String>> = mapOf(
        PlaceKind.MEDICAL to listOf("病院", "医院", "クリニック", "診療所", "内科", "外科", "耳鼻", "小児科", "整形"),
        PlaceKind.FOOD to listOf("食堂", "レストラン", "料理", "ダイニング", "キッチン", "定食", "食事処", "バーガー"),
        PlaceKind.SHOPPING to listOf("商店", "ストア", "ショップ", "電機", "カメラ", "ホームセンター"),
        PlaceKind.LEARNING to listOf("学校", "高校", "中学", "学園", "塾", "教室"),
        PlaceKind.SPORTS to listOf("体育館", "球場", "スタジアム", "ゴルフ", "テニス"),
        PlaceKind.OUTING to listOf("遊園地", "展望台", "庭園", "ランド", "海岸", "神社"),
        PlaceKind.LODGING to listOf("ホテル", "旅館", "hotel", "民宿"),
        PlaceKind.PUBLIC to listOf("公民館", "センター", "警察", "消防")
    )
}
