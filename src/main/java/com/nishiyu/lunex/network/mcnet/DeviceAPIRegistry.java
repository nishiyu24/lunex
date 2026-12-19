package com.nishiyu.lunex.network.mcnet;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * ネットワーク機器の種類の名前（{@code net.getDevices} などの {@code type}）。ブロックの ID に種類の名前が含まれていれば、その種類とみなす。
 * 名前の決め方は、{@link HashMap} の並びで最初に当たった種類。
 */
public final class DeviceAPIRegistry {
    private static final Map<String, Boolean> TYPES = new HashMap<>();

    static {
        // 判定の並びを変えないため、名前をすべてこの順に入れる（default・self は判定に使わない）
        for (String type : new String[]{"default", "screen", "portable_screen", "ar_glasses", "speaker", "self", "probe", "printer", "database", "camera"}) {
            TYPES.put(type, Boolean.TRUE);
        }
    }

    private DeviceAPIRegistry() {
    }

    public static Set<String> getRegisteredTypes() {
        return TYPES.keySet();
    }

    public static String getDeviceTypeFromBlockName(String blockName) {
        String lowerName = blockName.toLowerCase();
        for (String type : TYPES.keySet()) {
            if (!type.equals("default") && !type.equals("self") && lowerName.contains(type)) {
                return type;
            }
        }
        return blockName;
    }
}
