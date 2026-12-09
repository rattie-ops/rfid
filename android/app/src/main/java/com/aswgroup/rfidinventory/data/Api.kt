package com.aswgroup.rfidinventory.data

import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

data class ZoneDto(val id: Int, val code: String, val name: String)
data class SiteDto(val id: Int, val code: String, val name: String, val type: String, val system: String, val zones: List<ZoneDto>)
data class SessionDto(
    val id: Int, val name: String, val site_id: Int, val site: String, val status: String,
    val unique_epcs: Int, val unknown_epcs: Int, val expected_units: Int, val progress_pct: Double?,
)
data class ReadDto(val epc: String, val rssi: Int?)
data class ReadBatchDto(val device_id: String, val zone_id: Int?, val reads: List<ReadDto>)
data class ReadResultDto(val received: Int, val new_unique: Int, val total_unique: Int)
data class EncodeReq(val gtin: String, val count: Int = 1)
data class EncodeRes(val gtin: String, val epcs: List<String>)

/** Backend in /backend (FastAPI). */
interface RfidApi {
    @GET("api/sites") suspend fun sites(): List<SiteDto>
    @GET("api/sessions") suspend fun sessions(@Query("status") status: String = "open,counting"): List<SessionDto>
    @GET("api/sessions/{id}") suspend fun session(@Path("id") id: Int): SessionDto
    @POST("api/sessions/{id}/reads") suspend fun uploadReads(@Path("id") id: Int, @Body batch: ReadBatchDto): ReadResultDto
    @POST("api/encode/next") suspend fun nextEpcs(@Body req: EncodeReq): EncodeRes

    companion object {
        fun create(baseUrl: String, apiKey: String): RfidApi {
            val http = OkHttpClient.Builder()
                .connectTimeout(8, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
                .addInterceptor { chain ->
                    val b = chain.request().newBuilder()
                    if (apiKey.isNotBlank()) b.header("X-API-Key", apiKey)
                    chain.proceed(b.build())
                }.build()
            return Retrofit.Builder()
                .baseUrl(if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/")
                .client(http)
                .addConverterFactory(GsonConverterFactory.create())
                .build().create(RfidApi::class.java)
        }
    }
}
