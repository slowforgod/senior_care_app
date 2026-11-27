package carefull.qa.llm

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp

actual fun relayHttpEngine(): HttpClientEngine = OkHttp.create()
