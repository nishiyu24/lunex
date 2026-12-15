package com.nishiyu.lunex.bio.entity.grid;

/**
 * Files タブの「Grid Sample」から生成するサンプルプログラム（旧タートル IDE のスニペットを統合）。
 */
public final class MobGridTemplates {

    public static final String SAMPLE_FILE_NAME = "grid_miner.lua";

    public static final String SAMPLE_PROGRAM = """
            -- grid_miner.lua : グリッド移動・採掘のサンプル（旧タートル API の移植版）
            -- スロット番号は 1 始まり。1 番にツルハシ、2 番を回収先、3 番に燃料を入れておく。
            local TOOL, LOOT, FUEL = 1, 2, 3
            local LENGTH = 8

            if mob.getEnergy() < 2000 then
              mob.refuel(FUEL, 4)
            end
            print("facing: " .. mob.getFacing() .. " / energy: " .. mob.getEnergy())

            for i = 1, LENGTH do
              mob.dig(TOOL, LOOT, Direction.FRONT)
              if not mob.forward() then
                print("blocked at step " .. i)
                break
              end
            end

            mob.turnRight()
            mob.turnRight()
            for i = 1, LENGTH do
              mob.forward()
            end
            mob.releaseGrid()
            """;

    private MobGridTemplates() {
    }
}
