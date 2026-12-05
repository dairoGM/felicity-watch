package com.dairoroberto.felicitywatch.data.remote.dto

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName

/**
 * Respuesta paginada genérica de Felicity (`data.dataList`). "data" va crudo
 * por la misma razón que en [DeviceListResponse]: en errores la nube puede
 * mandar un string u objeto vacío en vez de la lista.
 */
data class FelicityListResponse(
    @SerializedName("code") val code: Int?,
    @SerializedName("message") val message: String?,
    @SerializedName("data") val data: JsonElement?
) {
    fun items(): List<JsonObject> {
        val data = this.data ?: return emptyList()
        if (!data.isJsonObject) return emptyList()
        val list = data.asJsonObject.get("dataList") ?: return emptyList()
        if (!list.isJsonArray) return emptyList()
        return list.asJsonArray.filter { it.isJsonObject }.map { it.asJsonObject }
    }
}

/**
 * Alarmas de un equipo en un rango (`device/device_warring_list`, con la
 * errata "warring" tal cual la usa la web de Felicity). Verificado contra el
 * servidor real: sin leftDate/rightDate responde 2002006 "darf nicht null
 * sein". Las fechas van en hora local de la planta, "yyyy-MM-dd HH:mm:ss".
 */
data class WarningListRequest(
    val deviceSn: String,
    val leftDate: String,
    val rightDate: String,
    val pageNum: Int = 1,
    val pageSize: Int = 200
)

/**
 * Historial de lecturas de UN día (`storageRealtimeData/list_storageRealtimeData_new`),
 * del más reciente al más antiguo, ~290 registros por día (uno cada 5 min más
 * los que el equipo manda al cambiar de estado). Cada registro pesa ~8 KB, así
 * que se pide paginado alrededor del momento que interesa, nunca el día entero.
 */
data class StorageHistoryRequest(
    val deviceSn: String,
    val dateStr: String,
    val pageNum: Int,
    val pageSize: Int
)
