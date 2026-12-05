package eu.kanade.tachiyomi

import android.app.Application
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.protobuf.ProtoBuf
import nl.adaptivity.xmlutil.XmlDeclMode
import nl.adaptivity.xmlutil.core.XmlVersion
import nl.adaptivity.xmlutil.serialization.XML
import org.koin.core.module.Module
import org.koin.dsl.module

@OptIn(ExperimentalSerializationApi::class)
fun createAppModule(app: Application): Module =
    module {
        single { app }

        single { NetworkHelper(app) }

        single { JavaScriptEngine(app) }

        single<Json> {
            Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            }
        }

        single<XML> {
            XML.v1 {
                policy {
                    ignoreUnknownChildren()
                    autoPolymorphic = true
                }
                xmlDeclMode = XmlDeclMode.Charset
                xmlVersion = XmlVersion.XML10
                setIndent(2)
            }
        }

        single<ProtoBuf> {
            ProtoBuf
        }
    }
