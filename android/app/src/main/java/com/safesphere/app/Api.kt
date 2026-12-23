package com.safesphere.app

import com.google.gson.Gson
import okhttp3.OkHttpClient
import retrofit2.Call
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.*
import java.io.IOException
import java.util.concurrent.TimeUnit

data class Profile(val id: Long, val email: String, val name: String)
data class Tokens(val profile: Profile, val access: String, val refresh: String, val recovery: String? = null)
data class Code(val code: String)
data class ContactResponse(val id: Long, val name: String, val phone: String, val priority: Int, val paired: Boolean)
data class ContactInput(val name: String, val phone: String, val priority: Int, val pairCode: String?, val unpair: Boolean)
data class Rule(val seconds: Int)
data class Point(val latitude: Double, val longitude: Double, val capturedAt: Long)
data class Summary(val id: String, val kind: String, val state: String, val occurredAt: Long)
data class Attempt(val contactId: Long, val name: String, val channel: String, val status: String, val updatedAt: Long)
data class Entry(val entry: String, val createdAt: Long = System.currentTimeMillis())
data class Detail(val alert: Summary, val location: Point?, val nextAt: Long?, val attempts: List<Attempt>, val history: List<Entry>)
data class Incoming(val alert: Summary, val sender: String, val location: Point?)
data class TimerState(val id: String, val dueAt: Long, val state: String)
data class CreateAlert(val id: String, val kind: String, val occurredAt: Long, val location: Point?)
data class SmsUpdate(val contactId: Long, val codeHash: String, val status: String)

interface Api {
    @POST("auth/register") fun register(@Body fields: Map<String,String>): Call<Tokens>
    @POST("auth/login") fun login(@Body fields: Map<String,String>): Call<Tokens>
    @POST("auth/reset") fun reset(@Body fields: Map<String,String>): Call<Code>
    @POST("auth/refresh") fun refresh(@Body fields: Map<String,String>): Call<Tokens>
    @POST("logout") fun logout(): Call<Unit>
    @GET("me") fun me(): Call<Profile>
    @PUT("me") fun rename(@Body body: Map<String,String>): Call<Profile>
    @POST("me/pair") fun pair(): Call<Code>
    @DELETE("devices/me") fun removeDevice(): Call<Unit>
    @PUT("devices/me") fun device(@Body body: Map<String,String>): Call<Unit>
    @GET("contacts") fun contacts(): Call<List<ContactResponse>>
    @POST("contacts") fun add(@Body body: ContactInput): Call<ContactResponse>
    @PUT("contacts/{id}") fun edit(@Path("id") id: Long, @Body body: ContactInput): Call<ContactResponse>
    @DELETE("contacts/{id}") fun delete(@Path("id") id: Long): Call<Unit>
    @GET("rule") fun rule(): Call<Rule>
    @PUT("rule") fun changeRule(@Body body: Rule): Call<Rule>
    @GET("alerts") fun history(): Call<List<Summary>>
    @POST("alerts") fun submit(@Body body: CreateAlert): Call<Detail>
    @GET("alerts/{id}") fun alert(@Path("id") id: String): Call<Detail>
    @POST("alerts/{id}/sms") fun sms(@Path("id") id: String, @Body body: SmsUpdate): Call<Detail>
    @POST("alerts/{id}/resolve") fun resolve(@Path("id") id: String): Call<Detail>
    @GET("inbox") fun inbox(): Call<List<Incoming>>
    @POST("inbox/{id}/ack") fun ack(@Path("id") id: String): Call<Unit>
    @POST("ack") fun smsAck(@Body code: Code): Call<Unit>
    @POST("timers") fun arm(@Body body: TimerState): Call<TimerState>
    @GET("timers") fun timers(): Call<List<TimerState>>
    @GET("timers/{id}") fun timer(@Path("id") id: String): Call<TimerState>
    @POST("timers/{id}/close") fun close(@Path("id") id: String, @Body fields: Map<String,String>): Call<TimerState>
}

class ApiError(val status: Int, message: String) : IOException(message)
fun <T> Call<T>.runCall(): T {
    val result = execute()
    if (!result.isSuccessful) {
        val error = runCatching { Gson().fromJson(result.errorBody()?.string(), Map::class.java)["message"] as? String }.getOrNull()
        throw ApiError(result.code(), error ?: when (result.code()) {
            401 -> "Session expired. Sign in again."
            429 -> "Request limit reached. Retry in a minute."
            else -> "Server returned ${result.code()}"
        })
    }
    return result.body() ?: throw IOException("Empty response")
}

fun apiFor(url: String, session: () -> Tokens?, save: (Tokens) -> Unit): Api {
    val client = OkHttpClient.Builder().callTimeout(9, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS).followRedirects(false).build()
    fun clientApi(http: OkHttpClient) = Retrofit.Builder().baseUrl(url).client(http)
        .addConverterFactory(GsonConverterFactory.create()).build().create(Api::class.java)
    val open = clientApi(client)
    val refreshLock = Any()
    return clientApi(client.newBuilder().addInterceptor { chain ->
        val request = chain.request()
        val tokens = session()
        if (tokens == null || request.url.encodedPath.startsWith("/auth/") || request.url.encodedPath == "/ack")
            return@addInterceptor chain.proceed(request)
        fun bearer(s: Tokens) = request.newBuilder().header("Authorization", "Bearer ${s.access}").build()
        val response = chain.proceed(bearer(tokens))
        if (response.code != 401) return@addInterceptor response
        response.close()
        val renewed = synchronized(refreshLock) {
            val current = session() ?: throw ApiError(401, "Sign in again")
            if (current.profile.id != tokens.profile.id) throw ApiError(401, "Session changed")
            if (current.access != tokens.access) current
            else open.refresh(mapOf("refresh" to current.refresh)).runCall().also(save)
        }
        chain.proceed(bearer(renewed))
    }.build())
}
