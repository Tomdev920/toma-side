package com.example.data

import com.example.BuildConfig
import okhttp3.ConnectionPool
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

object NetworkClient {
    /**
     * هوية التطبيق في كل نداء. Cloudflare بيرفض أي طلب من غير User-Agent
     * بـ 403 error code: 1010 — فالهيدر ده بيتحط على كل الطلبات من مكان واحد.
     */
    val userAgent: String = "TomaAndroid/" + BuildConfig.VERSION_NAME

    private val uaInterceptor = Interceptor { chain ->
        val req = chain.request()
        if (req.header("User-Agent").isNullOrEmpty()) {
            chain.proceed(req.newBuilder().header("User-Agent", userAgent).build())
        } else {
            chain.proceed(req)
        }
    }

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(uaInterceptor)
            .connectionPool(ConnectionPool(5, 3, TimeUnit.MINUTES))
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    val ws: OkHttpClient by lazy {
        http.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}
