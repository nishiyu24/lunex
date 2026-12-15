package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.bio.entity.grid.GridMath.GridDirection;
import com.nishiyu.lunex.lua.APIRegistry.LuaFunction;
import com.nishiyu.lunex.lua.APIRegistry.SuggestionDef;
import com.nishiyu.lunex.lua.APIRegistry.EntityAPIRegistry;
import com.nishiyu.lunex.api.bio.MobEntityAPI;
import com.nishiyu.lunex.lua.APIRegistry.MachineAPIRegistry;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 旧 TurtleAPI の機能が BioMob（mob 名前空間）へ移植されていることを、公開 API 面で検証する。
 */
class EntityLuaApiMigrationTest {

    /** 旧 TurtleAPI 関数 → 移植先 mob 関数 */
    private static final Map<String, String> LEGACY_TO_NEW = Map.of(
            "isTurtle", "isMechanical",
            "forward", "forward",
            "back", "back",
            "up", "up",
            "down", "down",
            "turnLeft", "turnLeft",
            "turnRight", "turnRight",
            "dig", "dig",
            "place", "place");

    private static Map<String, Method> luaFunctions() {
        return Arrays.stream(MobEntityAPI.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(LuaFunction.class))
                .collect(Collectors.toMap(Method::getName, Function.identity()));
    }

    @Test
    void everyLegacyTurtleFunctionHasAMobEquivalent() {
        Map<String, Method> fns = luaFunctions();
        for (Map.Entry<String, String> e : LEGACY_TO_NEW.entrySet()) {
            assertTrue(fns.containsKey(e.getValue()), "turtle." + e.getKey() + " の移植先 mob." + e.getValue() + " がない");
        }
    }

    @Test
    void movementFunctionsAreAsyncAndReturnBoolean() {
        Map<String, Method> fns = luaFunctions();
        for (String name : new String[]{"forward", "back", "up", "down", "turnLeft", "turnRight", "dig", "place"}) {
            Method m = fns.get(name);
            assertEquals(boolean.class, m.getReturnType(), name);
            assertTrue(m.getAnnotation(LuaFunction.class).isAsync(), name + " はエディタ上で非同期として扱う");
        }
        assertEquals(3, fns.get("dig").getParameterCount(), "dig(toolSlot, recoverySlot, direction)");
        assertEquals(2, fns.get("place").getParameterCount(), "place(slot, direction)");
    }

    @Test
    void gridSupportFunctionsAreExposed() {
        Set<String> names = luaFunctions().keySet();
        assertTrue(names.containsAll(Set.of(
                "getFacing", "isGridLocked", "releaseGrid", "getLastGridError",
                "getEnergy", "getMaxEnergy", "refuel",
                "getInventorySize", "getItemDetail", "getItemCount", "transferTo")));
    }

    @Test
    void luaFunctionsAreNotOverloaded() {
        // LuaJ の CoerceJavaToLua はオーバーロード解決が不安定なため 1 名前 1 メソッドとする
        long distinct = Arrays.stream(MobEntityAPI.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(LuaFunction.class)).map(Method::getName).distinct().count();
        long total = Arrays.stream(MobEntityAPI.class.getDeclaredMethods())
                .filter(m -> m.isAnnotationPresent(LuaFunction.class)).count();
        assertEquals(total, distinct);
    }

    @Test
    void editorSuggestionsContainGridApiAndDirectionConstants() {
        EntityAPIRegistry registry = new EntityAPIRegistry();
        Set<String> mobApis = registry.getSuggestions().stream()
                .filter(s -> "api".equals(s.type) && "mob".equals(s.module)).map(s -> s.name).collect(Collectors.toSet());
        assertTrue(mobApis.containsAll(Set.of("forward", "dig", "place", "refuel", "turnLeft")));

        Set<String> dirs = registry.getSuggestions().stream()
                .filter(s -> "enum".equals(s.type) && "Direction".equals(s.module)).map(s -> s.name).collect(Collectors.toSet());
        assertEquals(Set.copyOf(GridDirection.LUA_CONSTANTS), dirs);
    }

    @Test
    void biomobVmIdsResolveToEntityRegistry() {
        assertInstanceOf(EntityAPIRegistry.class, APIRegistry.getRegistryFor("biomob_1234"));
        assertInstanceOf(EntityAPIRegistry.class, APIRegistry.getRegistryFor("entity_1234"));
    }

    @Test
    void turtleVmIdsNoLongerHaveADedicatedRegistry() {
        APIRegistry legacy = APIRegistry.getRegistryFor("turtle_123");
        assertEquals(MachineAPIRegistry.class, legacy.getClass(), "turtle_ は既定のマシンレジストリへフォールバック");
        assertTrue(legacy.getSuggestions().stream().map((SuggestionDef s) -> s.module).noneMatch("turtle"::equals));
    }

    @Test
    void machineVmNoLongerReservesTurtleGlobal() {
        assertFalse(ServerLuaVM.BASE_SYSTEM_GLOBALS.contains("turtle"));
    }
}
