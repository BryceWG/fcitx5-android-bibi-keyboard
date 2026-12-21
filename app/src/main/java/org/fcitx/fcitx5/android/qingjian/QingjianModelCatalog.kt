/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.fcitx.fcitx5.android.qingjian

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.fcitx.fcitx5.android.R

@Serializable
data class QingjianModelPart(
    val name: String,
    val bytes: Long,
    val sha256: String,
)

@Serializable
data class QingjianModel(
    val id: String,
    val tag: String,
    val kind: String,
    val tier: String? = null,
    val title: String,
    val summary: String,
    val bytes: Long,
    val sha256: String,
    val parts: List<QingjianModelPart>,
)

@Serializable
data class QingjianModelCatalog(
    val models: List<QingjianModel>,
)

private val catalogJson = Json { ignoreUnknownKeys = true }

fun parseQingjianCatalog(text: String): QingjianModelCatalog = catalogJson.decodeFromString(text)

fun loadQingjianCatalog(context: Context): QingjianModelCatalog =
    context.resources.openRawResource(R.raw.qingjian_models).bufferedReader().use {
        parseQingjianCatalog(it.readText())
    }
