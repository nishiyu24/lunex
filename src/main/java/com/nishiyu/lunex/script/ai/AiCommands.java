package com.nishiyu.lunex.script.ai;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.nishiyu.lunex.bio.entity.CustomBioMobEntity;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * {@code /lunex ai …}（PE-5。権限 2）。
 * <ul>
 *   <li>{@code list}: 読み込んだ定義と誤り</li>
 *   <li>{@code set <モブ> <ID>} / {@code clear <モブ>}: AI を載せる・外す</li>
 *   <li>{@code command <モブ> <名前>}: {@code mob.on("command", …)} へ送る</li>
 *   <li>{@code status <モブ>}: 状態・失敗・実行中の枝</li>
 *   <li>{@code reset <モブ>}: 止めた AI をやり直す</li>
 *   <li>{@code reload}: データパックを除く定義（ワールドのフォルダ）を読み直す</li>
 * </ul>
 */
public final class AiCommands {

    private AiCommands() {
    }

    public static void register() {
        NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> e.getDispatcher().register(Commands.literal("lunex")
                .requires(s -> s.hasPermission(2))
                .then(Commands.literal("ai")
                        .then(Commands.literal("list").executes(AiCommands::list))
                        .then(Commands.literal("reload").executes(c -> {
                            AiDefinitions.rebuild();
                            return list(c);
                        }))
                        .then(Commands.literal("set").then(Commands.argument("mobs", EntityArgument.entities())
                                .then(Commands.argument("id", StringArgumentType.greedyString())
                                        .suggests((c, b) -> SharedSuggestionProvider.suggest(AiDefinitions.all().keySet(), b))
                                        .executes(c -> {
                                            String id = StringArgumentType.getString(c, "id").trim();
                                            if (AiDefinitions.get(id) == null) {
                                                c.getSource().sendFailure(Component.literal("unknown AI: " + id
                                                        + (AiDefinitions.problem(id) != null ? " (" + AiDefinitions.problem(id) + ")" : "")));
                                                return 0;
                                            }
                                            return each(c, ai -> ai.assign(id), "set " + id);
                                        }))))
                        .then(Commands.literal("clear").then(Commands.argument("mobs", EntityArgument.entities())
                                .executes(c -> each(c, MobAi::clear, "cleared"))))
                        .then(Commands.literal("reset").then(Commands.argument("mobs", EntityArgument.entities())
                                .executes(c -> each(c, MobAi::restart, "restarted"))))
                        .then(Commands.literal("command").then(Commands.argument("mobs", EntityArgument.entities())
                                .then(Commands.argument("name", StringArgumentType.greedyString())
                                        .executes(c -> {
                                            String name = StringArgumentType.getString(c, "name");
                                            return each(c, ai -> ai.command(name), "command " + name);
                                        }))))
                        .then(Commands.literal("status").then(Commands.argument("mobs", EntityArgument.entities())
                                .executes(AiCommands::status))))));
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        CommandSourceStack s = c.getSource();
        Map<String, AiDefinition> all = AiDefinitions.all();
        s.sendSuccess(() -> Component.literal(all.size() + " AI definitions, " + AiScheduler.activeCount() + " mobs, "
                + AiScheduler.threads() + " threads"), false);
        for (AiDefinition d : all.values()) {
            s.sendSuccess(() -> Component.literal(" " + d.id() + " (" + d.origin() + ", v" + d.version() + ")"), false);
        }
        for (Map.Entry<String, String> p : AiDefinitions.problems().entrySet()) {
            s.sendFailure(Component.literal(" " + p.getKey() + ": " + p.getValue()));
        }
        return all.size();
    }

    private static int status(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        List<CustomBioMobEntity> mobs = mobs(c);
        for (CustomBioMobEntity m : mobs) {
            String line = m.getName().getString() + ": " + m.ai.describe();
            c.getSource().sendSuccess(() -> Component.literal(line), false);
        }
        return mobs.size();
    }

    private static int each(CommandContext<CommandSourceStack> c, Consumer<MobAi> action, String what) throws CommandSyntaxException {
        List<CustomBioMobEntity> mobs = mobs(c);
        for (CustomBioMobEntity m : mobs) action.accept(m.ai);
        int n = mobs.size();
        c.getSource().sendSuccess(() -> Component.literal(what + ": " + n + " mobs"), true);
        return n;
    }

    private static List<CustomBioMobEntity> mobs(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        List<CustomBioMobEntity> out = new ArrayList<>();
        for (Entity e : EntityArgument.getEntities(c, "mobs")) if (e instanceof CustomBioMobEntity m) out.add(m);
        return out;
    }
}
