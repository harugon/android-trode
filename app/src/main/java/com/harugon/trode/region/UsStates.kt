package com.harugon.trode.region

import com.harugon.trode.R
import com.harugon.trode.i18n.txt

/** アメリカの州の名前（端末は国の名前しか持っていないので、文として用意する） */
object UsStates {
    private val names = mapOf(
        "AL" to R.string.state_al, "AK" to R.string.state_ak, "AZ" to R.string.state_az, "AR" to R.string.state_ar,
        "CA" to R.string.state_ca, "CO" to R.string.state_co, "CT" to R.string.state_ct, "DE" to R.string.state_de,
        "DC" to R.string.state_dc, "FL" to R.string.state_fl, "GA" to R.string.state_ga, "HI" to R.string.state_hi,
        "ID" to R.string.state_id, "IL" to R.string.state_il, "IN" to R.string.state_in, "IA" to R.string.state_ia,
        "KS" to R.string.state_ks, "KY" to R.string.state_ky, "LA" to R.string.state_la, "ME" to R.string.state_me,
        "MD" to R.string.state_md, "MA" to R.string.state_ma, "MI" to R.string.state_mi, "MN" to R.string.state_mn,
        "MS" to R.string.state_ms, "MO" to R.string.state_mo, "MT" to R.string.state_mt, "NE" to R.string.state_ne,
        "NV" to R.string.state_nv, "NH" to R.string.state_nh, "NJ" to R.string.state_nj, "NM" to R.string.state_nm,
        "NY" to R.string.state_ny, "NC" to R.string.state_nc, "ND" to R.string.state_nd, "OH" to R.string.state_oh,
        "OK" to R.string.state_ok, "OR" to R.string.state_or, "PA" to R.string.state_pa, "RI" to R.string.state_ri,
        "SC" to R.string.state_sc, "SD" to R.string.state_sd, "TN" to R.string.state_tn, "TX" to R.string.state_tx,
        "UT" to R.string.state_ut, "VT" to R.string.state_vt, "VA" to R.string.state_va, "WA" to R.string.state_wa,
        "WV" to R.string.state_wv, "WI" to R.string.state_wi, "WY" to R.string.state_wy
    )

    /** 州の符号（例: CA） */
    val codes: Set<String> get() = names.keys

    /** 画面の言語での名前（例: カリフォルニア）。知らない符号はそのまま出す */
    fun name(code: String): String = names[code]?.let { txt(it) } ?: code
}
