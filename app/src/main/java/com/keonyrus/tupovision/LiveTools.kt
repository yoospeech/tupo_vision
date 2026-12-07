package com.keonyrus.tupovision

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

internal class LiveTools(context: Context, placeCall: (Intent) -> Boolean) {
  private val dialer = ContactDialer(context, placeCall)
  private val nearby = NearbyPlaces(context)

  fun onSpeech(text: String) = dialer.onSpeech(text)

  fun onTurnComplete() = dialer.onTurnComplete()

  suspend fun execute(name: String, args: JSONObject): JSONObject =
      when (name) {
        "contact_dial" -> dialer.handle(args)
        "find_nearby_places" -> nearby.search(args.optString("query"), args.optBoolean("openNow"))
        else -> ToolResult.Failure("Unknown tool.")
      }.toJson()

  companion object {
    const val INSTRUCTIONS =
        " For an explicit request to call a contact, use contact_dial and follow its confirmation flow. " +
            "For a request about places near the user, use find_nearby_places before Google Search " +
            "and include the returned search area. If the user names an area, search that area directly. " +
            "Use current search results for opening hours and say when they cannot be verified."

    fun declarations(): JSONArray =
        JSONArray()
            .put(JSONObject().put("googleSearch", JSONObject()))
            .put(JSONObject().put("functionDeclarations", JSONArray()
                .put(declaration(
                    "contact_dial",
                    "Use only when the user explicitly asks to call a named contact. Search by name. " +
                        "For multiple matches, ask the user to choose, then select with the token and choice. " +
                        "Name the selected recipient and ask the user to say '전화 걸어' or 'place the call'. " +
                        "Wait for that separate reply before confirming with the token. Cancel if declined.",
                    "action", JSONObject()
                        .put("action", property("string").put("enum", JSONArray(listOf("search", "select", "confirm", "cancel"))))
                        .put("name", property("string"))
                        .put("token", property("string"))
                        .put("choice", property("integer")),
                ))
                .put(declaration(
                    "find_nearby_places",
                    "For explicit nearby searches, obtain the user's phone area. Then use Google Search " +
                        "with that area and the requested place or category. If location is unavailable, ask " +
                        "for a neighborhood. Verify opening hours with search before claiming a place is open.",
                    "query", JSONObject()
                        .put("query", property("string"))
                        .put("openNow", property("boolean")),
                ))))

    private fun property(type: String) = JSONObject().put("type", type)

    private fun declaration(name: String, description: String, required: String, properties: JSONObject) =
        JSONObject().put("name", name).put("description", description)
            .put("parameters", property("object")
                .put("required", JSONArray().put(required))
                .put("properties", properties))
  }
}

internal sealed interface ToolResult {
  data class Success(val value: String) : ToolResult
  data class Failure(val message: String) : ToolResult

  fun toJson(): JSONObject = when (this) {
    is Success -> JSONObject().put("result", value)
    is Failure -> JSONObject().put("error", message)
  }
}
