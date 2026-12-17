package me.arrow.movement.engine;

import com.google.gson.JsonObject;
import me.arrow.enums.MsgType;

/** Small local helpers for formatting the shared movement engine's results. */
public class MovementEngineUtil {
    private MovementEngineUtil() {
    }

    public static String value(JsonObject values, String key) {
        if (values == null || !values.has(key) || !values.get(key).isJsonPrimitive()) return theme("unknown");
        return theme(values.get(key).getAsString());
    }

    public static double number(JsonObject values, String key) {
        return values != null && values.has(key) && values.get(key).isJsonPrimitive()
                && values.getAsJsonPrimitive(key).isNumber() ? values.get(key).getAsDouble() : 0.0D;
    }

    public static boolean bool(JsonObject values, String key) {
        return values != null && values.has(key) && values.get(key).isJsonPrimitive()
                && values.getAsJsonPrimitive(key).isBoolean() && values.get(key).getAsBoolean();
    }

    public static String string(JsonObject values, String key, String fallback) {
        return values != null && values.has(key) && values.get(key).isJsonPrimitive()
                && values.getAsJsonPrimitive(key).isString() ? values.get(key).getAsString() : fallback;
    }

    public static String theme(Object value) {
        return MsgType.MAIN_THEME_COLOR.getMessage() + String.valueOf(value);
    }
}
