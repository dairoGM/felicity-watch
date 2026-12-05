package com.dairoroberto.felicitywatch.data.time

import okhttp3.Interceptor
import okhttp3.Response

/** Pasa la hora del servidor (encabezado `Date`) de cada respuesta a [TrustedClock]. */
class TrustedClockInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        // Una respuesta servida desde caché trae la fecha de cuando se guardó, no la de ahora.
        if (response.networkResponse != null && response.cacheResponse == null) {
            response.headers.getDate("Date")?.let { date ->
                TrustedClock.onServerDate(date.time, response.sentRequestAtMillis, response.receivedResponseAtMillis)
            }
        }
        return response
    }
}
