package com.nishiyu.lunex.lua;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.lua.LuaSchema.LuaType;
import com.nishiyu.lunex.script.lang.decl.Doc;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lua イベントの宣言（レジストリ {@code lunex:lua_event}。COMPILATION_SPEC §10.5 PX・決定 LJ）。
 * <p>
 * {@link #listenerName()} は {@code addEventListener} / {@code system.awaitEvent} で使うイベント名、
 * {@link #handlerName()} は発火時に呼ばれるグローバル関数名（{@code on_hurt} 等）。両者を分けて宣言することで、
 * 旧来のリスナー名（{@code "hurt"}）を保ったままハンドラ（{@code on_hurt}）を呼べる。
 * Java からの発火は宣言経由（{@code LuaEvents.HURT.get().fire(vm, amount, source)}）に限る。
 */
public final class LuaEventSpec {

    /** 発火元。 */
    public enum Source {
        /** Java（ワールド・API）から {@link #fire} で発火する。 */
        JAVA,
        /** スケジューラ（{@code scheduler.lua}）が呼ぶ（{@code on_init}）。Java からは発火できない。 */
        SCHEDULER
    }

    /** ハンドラが受け取る値 1 つ（Lua の型名だけ。Lunex Script の移行先の型は {@code ScriptModuleSpec} のイベントで宣言する）。 */
    public record Arg(String name, LuaType type) {
        /** エディタカタログ・旧形式の表記 {@code "型:名前"}。 */
        public String legacy() {
            return type.code() + ":" + name;
        }
    }

    /** イベントを受け取る VM。 */
    public interface Target {
        VmKind vmKind();

        /**
         * イベントを積む。{@code evenIfStopped} が偽なら、プログラムが動いていないときは捨てる。
         */
        void enqueueEvent(String listenerName, String handlerName, Object[] args, boolean evenIfStopped);
    }

    private final String listenerName;
    private final String handlerName;
    private final Set<VmKind> vmKinds;
    private final List<Arg> args;
    private final Doc doc;
    private final boolean hidden;
    private final Source source;
    private final Set<VmKind> warnedKinds = ConcurrentHashMap.newKeySet();

    private LuaEventSpec(Builder b) {
        this.listenerName = b.listenerName;
        this.handlerName = b.handlerName;
        this.vmKinds = Collections.unmodifiableSet(EnumSet.copyOf(b.vmKinds));
        this.args = List.copyOf(b.args);
        this.doc = b.doc;
        this.hidden = b.hidden;
        this.source = b.source;
    }

    public String listenerName() {
        return listenerName;
    }

    public String handlerName() {
        return handlerName;
    }

    public Set<VmKind> vmKinds() {
        return vmKinds;
    }

    public boolean appliesTo(VmKind kind) {
        return vmKinds.contains(kind);
    }

    /** ハンドラが受け取る引数。 */
    public List<Arg> args() {
        return args;
    }

    public Doc doc() {
        return doc;
    }

    /** エディタの補完に出さない（内部用の配送）。 */
    public boolean hidden() {
        return hidden;
    }

    public Source source() {
        return source;
    }

    /** プログラムが動いているときだけ配送する。 */
    public void fire(Target vm, Object... values) {
        dispatch(vm, values, false);
    }

    /** プログラムが止まっていても積む（旧 {@code forceTriggerEvent}）。 */
    public void fireEvenIfStopped(Target vm, Object... values) {
        dispatch(vm, values, true);
    }

    private void dispatch(Target vm, Object[] values, boolean evenIfStopped) {
        if (vm == null) return;
        if (source != Source.JAVA) throw new IllegalStateException(handlerName + " は Java から発火できない（" + source + "）");
        if (!vmKinds.contains(vm.vmKind())) {
            // 宣言外の VM への発火は配送しない（決定 LH: 黙って届けず、警告を 1 度出す）
            if (warnedKinds.add(vm.vmKind())) {
                Lunex.LOGGER.warn("[Lua] イベント {} は {} VM 向けに宣言されていない（宣言: {}）", listenerName, vm.vmKind(), vmKinds);
            }
            return;
        }
        vm.enqueueEvent(listenerName, handlerName, values, evenIfStopped);
    }

    public static Builder builder(String name, VmKind first, VmKind... rest) {
        return new Builder(name, EnumSet.of(first, rest));
    }

    public static final class Builder {
        private final String listenerName;
        private String handlerName;
        private final Set<VmKind> vmKinds;
        private final List<Arg> args = new ArrayList<>();
        private Doc doc = Doc.EMPTY;
        private boolean hidden;
        private Source source = Source.JAVA;

        private Builder(String listenerName, Set<VmKind> vmKinds) {
            this.listenerName = listenerName;
            this.handlerName = listenerName;
            this.vmKinds = vmKinds;
        }

        /** ハンドラのグローバル関数名（既定はリスナー名と同じ）。 */
        public Builder handler(String handlerName) {
            this.handlerName = handlerName;
            return this;
        }

        public Builder arg(String name, LuaType type) {
            for (Arg a : args) if (a.name().equals(name)) throw new IllegalArgumentException("引数名の重複: " + name);
            args.add(new Arg(name, type));
            return this;
        }

        public Builder describe(String ja, String en) {
            this.doc = Doc.of(ja, en);
            return this;
        }

        public Builder hidden() {
            this.hidden = true;
            return this;
        }

        public Builder firedByScheduler() {
            this.source = Source.SCHEDULER;
            return this;
        }

        public LuaEventSpec build() {
            return new LuaEventSpec(this);
        }
    }
}
