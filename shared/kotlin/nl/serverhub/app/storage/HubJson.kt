package nl.serverhub.app.storage

import kotlinx.serialization.json.Json

val HubJson = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false; isLenient = true; coerceInputValues = true }
