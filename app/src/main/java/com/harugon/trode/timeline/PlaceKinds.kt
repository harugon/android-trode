package com.harugon.trode.timeline

import androidx.annotation.StringRes
import com.harugon.trode.R
import com.harugon.trode.data.local.ExternalPlaceRef
import com.harugon.trode.data.local.PlaceEntity
import com.harugon.trode.i18n.localized
import com.harugon.trode.i18n.txt
import java.text.Normalizer

/**
 * 場所の種類（施設の種類から自動で決める。自宅・職場はここに入れず、種別 [PlaceEntity.effectiveCategory] で見分ける）
 *
 * 表示と集計（場所タブのアイコン・統計の「場所の種類」）だけに使い、判定や保存には使わない。
 */
enum class PlaceKind(@param:StringRes private val labelRes: Int) {
    FOOD(R.string.food_and_drink),
    SHOPPING(R.string.shopping),
    TRANSIT(R.string.transit),
    LEARNING(R.string.learning),
    MEDICAL(R.string.medical),
    SPORTS(R.string.exercise),
    OUTING(R.string.parks_and_sights),
    LODGING(R.string.lodging_2),
    PUBLIC(R.string.daily_life_and_public);

    val label: String get() = txt(labelRes)
}

/**
 * 施設の種類から場所の種類を決める
 *
 * 施設の種類は2か所に保存している（書式は同じ。OpenStreetMap はタグ `amenity=cafe`、OpenPOI は分類 `openpoi:cafe`、
 * Wikipedia は `wikipedia:station` など、Open Places は `openplaces:food_and_drink/cafe`、
 * FSQ OS Places は `fsq:dining_and_drinking/cafe_coffee_and_tea_house/cafe`）。
 * - ユーザーが名前を候補から選んだ施設の種類（[PlaceEntity.externalPlaceType]）。ユーザーが選んだ施設なので、こちらを先に使う
 * - 施設名を自動で取得したときの種類（[PlaceEntity.poiType]）
 *
 * 新しい問い合わせはしない。対応表にない種類は、キー（`shop=…` なら買い物）で大まかに決め、決められなければ null。
 *
 * android.* に依存しないため、JVMユニットテストで検証できる。
 */
object PlaceKinds {

    /**
     * 場所の種類（自宅・職場、施設の種類が分からない場所は null）
     *
     * 自動取得した施設と違う名前を自分で付けた場所は、名前から分かる種類（「〇〇歯科医院」）だけを使う。別の名前を付けたということは、
     * 自動取得した施設が隣の店などで、合っていなかったことが多い（友人の家に、隣のガソリンスタンドの種類を付けない）。
     */
    fun of(place: PlaceEntity): PlaceKind? = kindOf(place, ownType(place))

    /** 場所の種類を決めるのに使う施設の種類（自分で付けた名前と食い違うものは、別の施設の種類なので null） */
    fun typeOf(place: PlaceEntity): String? = agreeing(place, ownType(place))

    /**
     * 言葉で探すときの場所の種類（違う名前を自分で付けた場所でも、自動取得した施設の種類を手がかりに残す）
     *
     * 「いつもの店」と付けたカフェも、カフェで見つかるようにする。隣の店の種類のこともあるので、表示や集計には [of] を使う。
     */
    fun searchKindOf(place: PlaceEntity): PlaceKind? = kindOf(place, recordedType(place))

    /** 言葉で探すときの施設の種類（[searchKindOf] と同じ決まり。表示や集計には [typeOf] を使う） */
    fun searchTypeOf(place: PlaceEntity): String? = agreeing(place, recordedType(place))

    private fun kindOf(place: PlaceEntity, type: String?): PlaceKind? {
        if (place.effectiveCategory == PlaceEntity.CATEGORY_HOME || place.effectiveCategory == PlaceEntity.CATEGORY_WORK) return null
        return ownName(place)?.kind ?: ofType(type)
    }

    private fun agreeing(place: PlaceEntity, type: String?): String? {
        val own = ownName(place)
        return type?.takeIf { own == null || own.kind == ofType(it) }
    }

    /** 記録してある施設の種類のうち、この場所のものといえるもの（自動取得した施設と違う名前を付けた場所は、隣の店などの種類なので null） */
    private fun ownType(place: PlaceEntity): String? =
        recordedType(place)?.takeIf { place.poiName.isNullOrBlank() || !isNamedApart(place) }

    /**
     * 自動取得した施設の出どころ（なければ null）
     *
     * 「呼び方だけ変える」と答えた場所に付ける。候補から選んだ施設と同じに扱われるので、どんな名前にしても種類が残る。
     */
    fun autoFacility(place: PlaceEntity): ExternalPlaceRef? {
        val type = place.poiType?.takeIf { it.isNotBlank() && !place.poiName.isNullOrBlank() } ?: return null
        return ExternalPlaceRef(PoiSource.ofType(type).externalSource, id = null, attribution = place.poiAttribution, facilityType = type)
    }

    /** 自分で付けた名前から分かる、種類の細かい言い方（例: 歯科。分からなければ null） */
    fun ownNameLabel(place: PlaceEntity): String? = ownName(place)?.label

    /**
     * 自動取得した施設とは違う名前を、自分で付けた場所か（種類の分かる施設を候補から選んだ名前は除く）
     *
     * 同じ施設とみなす名前は [isSameName] で決める。
     */
    fun isNamedApart(place: PlaceEntity): Boolean {
        val name = place.name?.takeIf { it.isNotBlank() } ?: return false
        if (place.externalPlaceSource != null && !place.externalPlaceType.isNullOrBlank()) return false
        val poi = place.poiName?.takeIf { it.isNotBlank() } ?: return true
        return !isSameName(name, poi)
    }

    /**
     * 自分で付けた名前 [name] が、自動取得した施設 [poiName] を指しているか
     *
     * どちらかがもう一方を含む名前（「見本大学病院」と「見本大学病院 外来棟」）は、同じ施設とみなす。
     * 空白や記号の有無（「見本マート 駅前店」と「見本マート駅前」）は気にしない。
     */
    fun isSameName(name: String, poiName: String): Boolean {
        val a = letters(name)
        val b = letters(poiName)
        if (a.isEmpty() || b.isEmpty()) return normalize(name).trim() == normalize(poiName).trim()
        return a.contains(b) || b.contains(a)
    }

    private fun letters(text: String): String = normalize(text).lowercase().filter { it.isLetterOrDigit() }

    /** ガソリンスタンドか（種類は [PlaceKind.TRANSIT] だが、駅の絵では取り違えるので見分ける） */
    fun isFuelStation(place: PlaceEntity): Boolean =
        typeOf(place)?.substringAfterLast('/')?.substringAfterLast(':')?.substringAfterLast('=') in FUEL_TYPES

    private val FUEL_TYPES = setOf("gas_station", "fuel_station", "fuel")

    /**
     * 記録してある施設の種類
     *
     * 名前を候補から選んでいれば、その施設の種類（自動の施設名を断っていても使う。別の施設を選び直したことが多いため）。
     * 選んでいなければ（自由入力・未命名・種類を保存する前に選んだ名前）、自動取得の施設の種類。自動の施設名を断った場所は null。
     */
    private fun recordedType(place: PlaceEntity): String? {
        place.externalPlaceType?.takeIf { it.isNotBlank() && place.externalPlaceSource != null }?.let { return it }
        if (place.poiDismissedAt != null) return null
        return place.poiType
    }

    private class OwnName(pattern: String, val label: String?, val kind: PlaceKind) {
        val pattern = Regex("(?:$pattern)$")
    }

    private fun ownName(place: PlaceEntity): OwnName? {
        val name = place.name?.takeIf { it.isNotBlank() } ?: return null
        if (ofType(recordedType(place)) != null && !isNamedApart(place)) return null
        // 「見本歯科 駅前院」のように、支店の名前が後ろに付くことがある
        val words = normalize(name).split(Regex("[\\s()・]+"))
        return OWN_NAMES.firstOrNull { own -> words.any { own.pattern.containsMatchIn(it) } }
    }

    private fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    /**
     * 自分で付けた名前の終わりの言葉と、種類（先に書いたものほど優先する）
     *
     * 日本語の名前は、終わりの言葉が施設の種類になる（「大学病院」は病院）。「公園前の店」のような途中の言葉では決めない。
     */
    private val OWN_NAMES: List<OwnName> by localized {
        listOf(
            OwnName("(?:歯科|歯医者|デンタル)(?:医院|クリニック|診療所|オフィス)?", txt(R.string.dentist), PlaceKind.MEDICAL),
            OwnName("眼科(?:医院|クリニック)?", txt(R.string.eye_clinic), PlaceKind.MEDICAL),
            OwnName("(?:皮膚科|皮フ科)(?:医院|クリニック)?", txt(R.string.dermatologist), PlaceKind.MEDICAL),
            OwnName("耳鼻(?:咽喉)?科(?:医院|クリニック)?", txt(R.string.ent_clinic), PlaceKind.MEDICAL),
            OwnName("小児科(?:医院|クリニック)?", txt(R.string.pediatrician), PlaceKind.MEDICAL),
            OwnName("整形外科(?:医院|クリニック)?", txt(R.string.orthopedic_clinic), PlaceKind.MEDICAL),
            OwnName("内科(?:医院|クリニック)?", txt(R.string.internal_medicine), PlaceKind.MEDICAL),
            OwnName("動物病院|動物医療センター|ペットクリニック", txt(R.string.vet), PlaceKind.MEDICAL),
            OwnName("病院|医院|クリニック|診療所", null, PlaceKind.MEDICAL),
            OwnName("薬局", txt(R.string.pharmacy), PlaceKind.MEDICAL),
            OwnName("カフェ|喫茶店?|珈琲店?|コーヒー店?", txt(R.string.cafe), PlaceKind.FOOD),
            OwnName("居酒屋|酒場", txt(R.string.izakaya), PlaceKind.FOOD),
            OwnName("ラーメン屋?|らーめん", txt(R.string.ramen), PlaceKind.FOOD),
            OwnName("寿司屋?|鮨", txt(R.string.sushi), PlaceKind.FOOD),
            OwnName("焼肉屋?", txt(R.string.bbq_2), PlaceKind.FOOD),
            OwnName("パン屋|ベーカリー", txt(R.string.bakery), PlaceKind.FOOD),
            OwnName("食堂|レストラン|料理店|定食屋", txt(R.string.restaurant), PlaceKind.FOOD),
            OwnName("ドラッグストア", txt(R.string.drugstore), PlaceKind.SHOPPING),
            OwnName("スーパー(?:マーケット)?", txt(R.string.supermarket), PlaceKind.SHOPPING),
            OwnName("コンビニ", txt(R.string.convenience_store), PlaceKind.SHOPPING),
            OwnName("書店|本屋", txt(R.string.bookstore), PlaceKind.SHOPPING),
            OwnName("百貨店|デパート", txt(R.string.department_store), PlaceKind.SHOPPING),
            OwnName("美容院|美容室|理容室|理髪店|床屋", txt(R.string.hair_salon_or_barber), PlaceKind.SHOPPING),
            OwnName("図書館", txt(R.string.library), PlaceKind.LEARNING),
            OwnName("保育園|幼稚園|こども園", txt(R.string.nursery_or_kindergarten), PlaceKind.LEARNING),
            OwnName("小学校|中学校|高校|高等学校", txt(R.string.school), PlaceKind.LEARNING),
            OwnName("大学", txt(R.string.university), PlaceKind.LEARNING),
            OwnName("ジム", txt(R.string.gym), PlaceKind.SPORTS),
            OwnName("体育館", txt(R.string.gymnasium), PlaceKind.SPORTS),
            OwnName("公園", txt(R.string.park), PlaceKind.OUTING),
            OwnName("美術館|博物館", txt(R.string.museum_2), PlaceKind.OUTING),
            OwnName("動物園|水族館|映画館|遊園地", null, PlaceKind.OUTING),
            OwnName("ホテル|旅館", txt(R.string.hotel_or_inn), PlaceKind.LODGING),
            OwnName("空港", txt(R.string.airport), PlaceKind.TRANSIT),
            OwnName("駅", txt(R.string.station), PlaceKind.TRANSIT),
            OwnName("郵便局", txt(R.string.post_office), PlaceKind.PUBLIC),
            OwnName("銀行", txt(R.string.bank), PlaceKind.PUBLIC),
            OwnName("市役所|区役所|役場", txt(R.string.government_office), PlaceKind.PUBLIC)
        )
    }

    /** 施設の種類の文字列から（分からなければ null） */
    fun ofType(type: String?): PlaceKind? {
        val t = type?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return when {
            t.startsWith(OpenPoiApi.TYPE_PREFIX) -> OPEN_POI[t.removePrefix(OpenPoiApi.TYPE_PREFIX)]
            t.startsWith(WikipediaGeoSearch.TYPE_PREFIX) ->
                if (t == WikipediaGeoSearch.TYPE_STATION) PlaceKind.TRANSIT else PlaceKind.OUTING
            t.startsWith(OpenPlacesApi.TYPE_PREFIX) ->
                OPEN_PLACES_DETAIL[OpenPlacesApi.detailCategoryOf(t)] ?: OPEN_PLACES[OpenPlacesApi.topCategoryOf(t)]
            t.startsWith(FsqOsPlaces.TYPE_PREFIX) -> fsq(t)
            else -> OSM[t] ?: osmByKey(t)
        }
    }

    /**
     * FSQ OS Places の分類の階層（細かい方から見て、決まらなければ大分類）
     *
     * 宿泊は旅行・交通の下、学校は公共の下にあるので、階層の途中も見る。
     */
    private fun fsq(type: String): PlaceKind? {
        val path = FsqOsPlaces.categoryPath(type)
        path.asReversed().forEach { slug ->
            FSQ_DETAIL[slug]?.let { return it }
            if (FSQ_LEARNING_WORDS.any { slug.contains(it) }) return PlaceKind.LEARNING
        }
        return path.firstOrNull()?.let { FSQ_TOP[it] }
    }

    /** FSQ OS Places の大分類（FsqOsPlaces.TOP_LABELS と同じ並び） */
    private val FSQ_TOP: Map<String, PlaceKind> = mapOf(
        "arts_and_entertainment" to PlaceKind.OUTING,
        "business_and_professional_services" to PlaceKind.PUBLIC,
        "community_and_government" to PlaceKind.PUBLIC,
        "dining_and_drinking" to PlaceKind.FOOD,
        "event" to PlaceKind.OUTING,
        "health_and_medicine" to PlaceKind.MEDICAL,
        "landmarks_and_outdoors" to PlaceKind.OUTING,
        "retail" to PlaceKind.SHOPPING,
        "sports_and_recreation" to PlaceKind.SPORTS,
        "travel_and_transportation" to PlaceKind.TRANSIT
    )

    /** 大分類だけでは決めにくい FSQ OS Places の分類（OpenStreetMap・Open Places の対応表とそろえる。PlaceKindsTest で守る） */
    private val FSQ_DETAIL: Map<String, PlaceKind> = mapOf(
        "lodging" to PlaceKind.LODGING,
        "hotel" to PlaceKind.LODGING,
        "park" to PlaceKind.OUTING,
        "pharmacy" to PlaceKind.MEDICAL,
        "drugstore" to PlaceKind.SHOPPING,
        "gas_station" to PlaceKind.TRANSIT,
        "fuel_station" to PlaceKind.TRANSIT,
        "library" to PlaceKind.LEARNING,
        "education" to PlaceKind.LEARNING,
        "child_care_service" to PlaceKind.LEARNING,
        "spiritual_center" to PlaceKind.OUTING,
        "bath_house" to PlaceKind.OUTING,
        "sauna" to PlaceKind.OUTING,
        "campground" to PlaceKind.LODGING,
        "stadium" to PlaceKind.SPORTS,
        "bowling_alley" to PlaceKind.SPORTS,
        "hair_salon" to PlaceKind.SHOPPING,
        "barbershop" to PlaceKind.SHOPPING,
        "nail_salon" to PlaceKind.SHOPPING
    )

    /** 名前に含まれていれば学びとする FSQ OS Places の分類 */
    private val FSQ_LEARNING_WORDS = listOf("school", "university", "college")

    /** 対応表にない OpenStreetMap のタグを、キーで大まかに決める */
    private fun osmByKey(tag: String): PlaceKind? {
        val key = tag.substringBefore('=')
        val value = tag.substringAfter('=', "")
        return when (key) {
            "shop" -> PlaceKind.SHOPPING
            "healthcare" -> PlaceKind.MEDICAL
            "office" -> PlaceKind.PUBLIC
            "tourism" -> PlaceKind.OUTING
            "leisure" -> if (value in SPORTS_LEISURE) PlaceKind.SPORTS else PlaceKind.OUTING
            "railway", "public_transport" -> PlaceKind.TRANSIT
            "amenity" -> PlaceKind.PUBLIC
            else -> null
        }
    }

    private val SPORTS_LEISURE = setOf(
        "fitness_centre", "sports_centre", "stadium", "swimming_pool", "pitch", "track",
        "golf_course", "sports_hall", "ice_rink", "fitness_station", "dance", "bowling_alley"
    )

    /** OpenStreetMap のタグ（OverpassPoi.TYPE_LABELS に出てくるものと、よく見るもの） */
    private val OSM: Map<String, PlaceKind> = buildMap {
        listOf("cafe", "restaurant", "fast_food", "food_court", "bar", "pub", "ice_cream", "biergarten")
            .forEach { put("amenity=$it", PlaceKind.FOOD) }
        listOf("bakery", "confectionery", "pastry", "deli").forEach { put("shop=$it", PlaceKind.FOOD) }
        put("amenity=marketplace", PlaceKind.SHOPPING)
        listOf("school", "kindergarten", "university", "college", "library", "language_school", "driving_school", "music_school", "childcare")
            .forEach { put("amenity=$it", PlaceKind.LEARNING) }
        listOf("hospital", "clinic", "doctors", "dentist", "pharmacy", "veterinary")
            .forEach { put("amenity=$it", PlaceKind.MEDICAL) }
        listOf("bus_station", "ferry_terminal", "fuel", "taxi", "car_rental", "charging_station")
            .forEach { put("amenity=$it", PlaceKind.TRANSIT) }
        put("railway=station", PlaceKind.TRANSIT)
        put("railway=halt", PlaceKind.TRANSIT)
        put("public_transport=station", PlaceKind.TRANSIT)
        listOf("cinema", "theatre", "arts_centre", "karaoke_box", "planetarium", "place_of_worship", "public_bath")
            .forEach { put("amenity=$it", PlaceKind.OUTING) }
        // 店のタグでも、品物を売る店ではないもの
        listOf("laundry", "dry_cleaning", "car_repair").forEach { put("shop=$it", PlaceKind.PUBLIC) }
        listOf("hotel", "hostel", "guest_house", "motel", "apartment", "camp_site", "chalet")
            .forEach { put("tourism=$it", PlaceKind.LODGING) }
        listOf("park", "garden", "playground", "nature_reserve", "beach_resort", "water_park")
            .forEach { put("leisure=$it", PlaceKind.OUTING) }
    }

    /** OpenPOI の分類（OpenPoiApi.TYPE_LABELS と同じ並び） */
    private val OPEN_POI: Map<String, PlaceKind> = mapOf(
        "restaurant" to PlaceKind.FOOD,
        "cafe" to PlaceKind.FOOD,
        "fast_food" to PlaceKind.FOOD,
        "bakery" to PlaceKind.FOOD,
        "bar_izakaya" to PlaceKind.FOOD,
        "grocery" to PlaceKind.SHOPPING,
        "convenience_store" to PlaceKind.SHOPPING,
        "retail_other" to PlaceKind.SHOPPING,
        "lodging" to PlaceKind.LODGING,
        "tourism" to PlaceKind.OUTING,
        "medical" to PlaceKind.MEDICAL,
        "education" to PlaceKind.LEARNING,
        "public_facility" to PlaceKind.PUBLIC,
        "finance" to PlaceKind.PUBLIC,
        "service_other" to PlaceKind.PUBLIC,
        "station" to PlaceKind.TRANSIT
    )

    /** Open Places の大カテゴリ（OpenPlacesApi.TOP_CATEGORIES と同じ並び） */
    private val OPEN_PLACES: Map<String, PlaceKind> = mapOf(
        "food_and_drink" to PlaceKind.FOOD,
        "shopping" to PlaceKind.SHOPPING,
        "lodging" to PlaceKind.LODGING,
        "travel_and_transportation" to PlaceKind.TRANSIT,
        "health_care" to PlaceKind.MEDICAL,
        "education" to PlaceKind.LEARNING,
        "services_and_business" to PlaceKind.PUBLIC,
        "lifestyle_services" to PlaceKind.PUBLIC,
        "community_and_government" to PlaceKind.PUBLIC,
        "cultural_and_historic" to PlaceKind.OUTING,
        "arts_and_entertainment" to PlaceKind.OUTING,
        "sports_and_recreation" to PlaceKind.SPORTS,
        "geographic_entities" to PlaceKind.OUTING
    )

    /**
     * 大カテゴリだけでは決めにくい Open Places の詳細カテゴリ（大カテゴリより先に見る）
     *
     * OpenStreetMap・FSQ OS Places の対応表とそろえる（公園は公園・観光、薬局は医療、ガソリンスタンドは駅・交通。PlaceKindsTest で守る）。
     * 保存した種類に途中の階層は残らないので、下の分類も1つずつ書く。
     */
    private val OPEN_PLACES_DETAIL: Map<String, PlaceKind> = buildMap {
        put("pharmacy", PlaceKind.MEDICAL)
        put("gym", PlaceKind.SPORTS)
        listOf("gas_station", "train_station", "bus_station", "airport").forEach { put(it, PlaceKind.TRANSIT) }
        listOf("park", "dog_park", "national_park", "state_park", "playground", "water_park").forEach { put(it, PlaceKind.OUTING) }
        listOf("public_bath_house", "onsen", "sauna").forEach { put(it, PlaceKind.OUTING) }
        listOf(
            "stadium_arena", "stadium", "arena", "baseball_stadium", "basketball_stadium", "football_stadium",
            "rugby_stadium", "soccer_stadium", "tennis_stadium", "track_stadium", "hockey_arena", "cricket_ground"
        ).forEach { put(it, PlaceKind.SPORTS) }
        listOf("hair_salon", "hair_stylist", "kids_hair_salon", "barber", "mens_grooming_salon", "beauty_salon", "nail_salon")
            .forEach { put(it, PlaceKind.SHOPPING) }
        listOf("child_care_and_day_care", "day_care_preschool").forEach { put(it, PlaceKind.LEARNING) }
        listOf("veterinary_care", "veterinarian", "animal_hospital", "emergency_pet_hospital").forEach { put(it, PlaceKind.MEDICAL) }
        listOf(
            "automotive_service", "automotive_repair", "auto_body_shop", "auto_detailing", "car_wash", "car_inspection",
            "oil_change_station", "tire_shop", "tire_dealer_and_repair", "motorcycle_repair"
        ).forEach { put(it, PlaceKind.PUBLIC) }
    }
}
