package com.nishiyu.lunex.bio.entity.grid;

import net.minecraft.util.Mth;
import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.function.IntConsumer;

/**
 * mechanical の BioMob の稼働用エネルギーバッファ（旧タートルの FE バッファを移植）。
 * <p>
 * 外部からは受電のみ可能（{@code Capabilities.EnergyStorage.ENTITY} として公開）、
 * 取り出しはグリッド動作のコスト消費 {@link #consume(int)} のみで行う。
 */
public class MobEnergyBuffer implements IEnergyStorage {

    public static final int DEFAULT_CAPACITY = 100_000;
    public static final int DEFAULT_RECEIVE_RATE = 1_000;

    private final int capacity;
    private final int maxReceive;
    private final IntConsumer onChanged;
    private int stored;

    public MobEnergyBuffer(IntConsumer onChanged) {
        this(DEFAULT_CAPACITY, DEFAULT_RECEIVE_RATE, onChanged);
    }

    public MobEnergyBuffer(int capacity, int maxReceive, IntConsumer onChanged) {
        this.capacity = Math.max(0, capacity);
        this.maxReceive = Math.max(0, maxReceive);
        this.onChanged = onChanged != null ? onChanged : v -> {
        };
    }

    /** 稼働コストを消費する。残量不足なら何も消費せず false。 */
    public boolean consume(int amount) {
        if (amount <= 0) return true;
        if (this.stored < amount) return false;
        setStored(this.stored - amount);
        return true;
    }

    /** 燃料投入など内部からの直接加算（受電レート制限なし）。実際に加算した量を返す。 */
    public int add(int amount) {
        if (amount <= 0) return 0;
        int added = Math.min(amount, this.capacity - this.stored);
        if (added > 0) setStored(this.stored + added);
        return added;
    }

    public void setStored(int value) {
        int clamped = Mth.clamp(value, 0, this.capacity);
        if (clamped != this.stored) {
            this.stored = clamped;
            this.onChanged.accept(clamped);
        }
    }

    public int space() {
        return this.capacity - this.stored;
    }

    @Override
    public int receiveEnergy(int toReceive, boolean simulate) {
        if (toReceive <= 0) return 0;
        int received = Math.min(Math.min(toReceive, this.maxReceive), space());
        if (!simulate && received > 0) setStored(this.stored + received);
        return received;
    }

    @Override
    public int extractEnergy(int toExtract, boolean simulate) {
        return 0;
    }

    @Override
    public int getEnergyStored() {
        return this.stored;
    }

    @Override
    public int getMaxEnergyStored() {
        return this.capacity;
    }

    @Override
    public boolean canExtract() {
        return false;
    }

    @Override
    public boolean canReceive() {
        return true;
    }
}
