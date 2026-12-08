package com.keonyrus.tupovision

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject

internal class LiveTools(private val context: Context, placeCall: (Intent) -> Boolean) {
  private val dialer = ContactDialer(context, placeCall)

  fun onSpeech(text: String) = dialer.onSpeech(text)

  fun onTurnComplete() = dialer.onTurnComplete()

  suspend fun execute(name: String, args: JSONObject): JSONObject =
      when (name) {
        "contact_dial" -> dialer.handle(args)
        "get_current_location" -> currentPhoneLocation(context)?.let { ToolResult.Success(it) }
            ?: ToolResult.Failure("Phone location is unavailable. Ask for a starting point if needed.")
        else -> ToolResult.Failure("Unknown tool.")
      }.toJson()

  companion object {
    const val INSTRUCTIONS =
        " For an explicit request to call a contact, use contact_dial and follow its confirmation flow. " +
            "Use Google Search for nearby places, station locations, directions and opening hours. " +
            "Use the phone location as the starting point when the user says 'here'. Use an explicit " +
            "starting point from the user when supplied. For requests that depend on where the user is " +
            "right now, refresh the session location with get_current_location. " +
            "Say when current details cannot be verified."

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
                .put(JSONObject()
                    .put("name", "get_current_location")
                    .put("description", "Refresh the approximate phone location for any request that depends on where the user is."))))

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
