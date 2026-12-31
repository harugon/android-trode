package com.harugon.trode.region

import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/** 大きい国の中の地方（アメリカは州、インドネシアは島、トルコは地理的な地方）の名前。端末は国の名前しか持っていないので、文として用意する */
object RegionAreas {
    private val names = mapOf(
        "US-AL" to R.string.state_al, "US-AK" to R.string.state_ak, "US-AZ" to R.string.state_az, "US-AR" to R.string.state_ar,
        "US-CA" to R.string.state_ca, "US-CO" to R.string.state_co, "US-CT" to R.string.state_ct, "US-DE" to R.string.state_de,
        "US-DC" to R.string.state_dc, "US-FL" to R.string.state_fl, "US-GA" to R.string.state_ga, "US-HI" to R.string.state_hi,
        "US-ID" to R.string.state_id, "US-IL" to R.string.state_il, "US-IN" to R.string.state_in, "US-IA" to R.string.state_ia,
        "US-KS" to R.string.state_ks, "US-KY" to R.string.state_ky, "US-LA" to R.string.state_la, "US-ME" to R.string.state_me,
        "US-MD" to R.string.state_md, "US-MA" to R.string.state_ma, "US-MI" to R.string.state_mi, "US-MN" to R.string.state_mn,
        "US-MS" to R.string.state_ms, "US-MO" to R.string.state_mo, "US-MT" to R.string.state_mt, "US-NE" to R.string.state_ne,
        "US-NV" to R.string.state_nv, "US-NH" to R.string.state_nh, "US-NJ" to R.string.state_nj, "US-NM" to R.string.state_nm,
        "US-NY" to R.string.state_ny, "US-NC" to R.string.state_nc, "US-ND" to R.string.state_nd, "US-OH" to R.string.state_oh,
        "US-OK" to R.string.state_ok, "US-OR" to R.string.state_or, "US-PA" to R.string.state_pa, "US-RI" to R.string.state_ri,
        "US-SC" to R.string.state_sc, "US-SD" to R.string.state_sd, "US-TN" to R.string.state_tn, "US-TX" to R.string.state_tx,
        "US-UT" to R.string.state_ut, "US-VT" to R.string.state_vt, "US-VA" to R.string.state_va, "US-WA" to R.string.state_wa,
        "US-WV" to R.string.state_wv, "US-WI" to R.string.state_wi, "US-WY" to R.string.state_wy,
        "ID-JW" to R.string.area_id_jw, "ID-BA" to R.string.area_id_ba, "ID-SM" to R.string.area_id_sm, "ID-SL" to R.string.area_id_sl,
        "ID-KA" to R.string.area_id_ka, "ID-NU" to R.string.area_id_nu, "ID-PP" to R.string.area_id_pp, "ID-ML" to R.string.area_id_ml,
        "TL-TL" to R.string.area_tl_tl,
        "TR-MR" to R.string.area_tr_mr, "TR-EG" to R.string.area_tr_eg, "TR-CA" to R.string.area_tr_ca, "TR-MD" to R.string.area_tr_md,
        "TR-BS" to R.string.area_tr_bs, "TR-SE" to R.string.area_tr_se, "TR-EA" to R.string.area_tr_ea
    )

    /** 地方の符号（例: US-CA） */
    val codes: Set<String> get() = names.keys

    /** 画面の言語での名前（例: カリフォルニア）。知らない符号はそのまま出す */
    fun name(code: String): String = names[code]?.let { txt(it) } ?: code
}
