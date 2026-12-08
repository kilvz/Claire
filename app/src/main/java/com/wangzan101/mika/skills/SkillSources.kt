package com.wangzan101.mika.skills

import com.wangzan101.mika.core.learn.skills.SkillFetch
import com.wangzan101.mika.core.net.NetProxy
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**Import the copy used for skill download [SkillFetch]: Go to Settings › Network Agent (the same set as the tuning model).*/
object SkillSources {
    val fetch: SkillFetch by lazy {
        SkillFetch(NetProxy.shared.client(OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)))
    }
}
