package carefull.qa.llm

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin

actual fun relayHttpEngine(): HttpClientEngine = Darwin.create()
