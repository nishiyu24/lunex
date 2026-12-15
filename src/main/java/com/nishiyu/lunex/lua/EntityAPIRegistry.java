package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.bio.entity.grid.GridDirection;
import com.nishiyu.lunex.lua.APIRegistry;
import com.nishiyu.lunex.lua.SuggestionDef;
import com.nishiyu.lunex.api.lua.bio.CustomGoalAPI;
import com.nishiyu.lunex.api.lua.bio.EntitySystemAPI;
import com.nishiyu.lunex.api.lua.bio.MobEntityAPI;

import java.util.ArrayList;
import java.util.List;

public class EntityAPIRegistry extends APIRegistry {

    @Override
    protected void registerAPIs() {
        registerAPIClass("mob", MobEntityAPI.class);
        registerAPIClass("goal", CustomGoalAPI.class);
        registerAPIClass("system", EntitySystemAPI.class);
    }

    @Override
    protected void registerConstants() {
        super.registerConstants();
        // mob.dig / mob.place で使う方向定数（旧タートル IDE から移植）
        for (String dir : GridDirection.LUA_CONSTANTS) {
            suggestions.add(new SuggestionDef("enum", "Direction", dir, new ArrayList<>(), List.of("str:value"),
                    "方向を指定する定数", "Constant for specifying direction", false, true, List.of("Out")));
        }
    }
}