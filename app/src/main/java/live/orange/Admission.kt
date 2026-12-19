package live.orange

import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException

/** Short-lived and kept only in memory. Never persist or log the response or the bearer. */
internal class Admission(val config:Gateway,val access:String,ttl:Int=300) {
    private val until=android.os.SystemClock.elapsedRealtime()+(ttl-20).coerceAtLeast(0)*1000L
    val valid get()=android.os.SystemClock.elapsedRealtime()<until
}
internal typealias Admit = (String,(Admission?,Int)->Unit) -> Call?

internal fun admissionRequest(server:String):Request {
    val origin=requireNotNull(origin(server))
    return Request.Builder().url("$origin/session").post(ByteArray(0).toRequestBody()).build()
}

internal fun parseAdmission(raw:String):Admission {
    val obj=JSONObject(raw)
    val access=obj.getString("access")
    require(obj.getInt("expiresIn") in 1..600 && access.startsWith("v1.") && access.length in 48..512 && access.all {it.code in 33..126})
    return Admission(parseConfig(raw),access,obj.getInt("expiresIn"))
}

internal fun OkHttpClient.admit(server:String,done:(Admission?,Int)->Unit):Call {
    return newCall(admissionRequest(server)).apply {
        enqueue(object:Callback {
            override fun onFailure(call:Call,e:IOException)=done(null,0)
            override fun onResponse(call:Call,response:Response) {
                val result=runCatching {response.use {
                    if(it.isSuccessful) parseAdmission(it.peekBody(32768).string()) else null
                }}.getOrNull()
                done(result,response.code)
            }
        })
    }
}
