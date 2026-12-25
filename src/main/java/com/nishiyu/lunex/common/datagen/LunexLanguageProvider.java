package com.nishiyu.lunex.common.datagen;

import com.nishiyu.lunex.Lunex;
import com.nishiyu.lunex.bio.entity.ModBehaviors;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterTranslations;
import com.nishiyu.lunex.common.item.ARGlassesItem;
import com.nishiyu.lunex.common.item.InactiveBookItem;
import com.nishiyu.lunex.common.item.PortableScreenItem;
import com.nishiyu.lunex.common.item.ProgramDiskItem;
import com.nishiyu.lunex.common.item.TabletItem;
import com.nishiyu.lunex.common.registry.ModRegistries;
import com.nishiyu.lunex.common.util.Ownership;
import com.nishiyu.lunex.common.util.WorkspaceFiles;
import com.nishiyu.lunex.common.block.RouterBlock;
import com.nishiyu.lunex.machine.compress.CompressText;
import net.minecraft.data.DataGenerator;
import net.minecraft.data.PackOutput;
import net.neoforged.neoforge.common.data.LanguageProvider;
import net.neoforged.neoforge.data.event.GatherDataEvent;
import net.neoforged.neoforge.registries.DeferredHolder;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;

/**
 * データ生成（言語ファイル {@code en_us} / {@code ja_jp}）。
 * <p>
 * 翻訳は次の 3 経路で集める。
 * <ul>
 *   <li>{@link ModRegistries} の {@link Translatable} 付き DeferredHolder（ブロック・アイテム・エンティティ名と説明）</li>
 *   <li>{@link ITranslationGatherer} を実装したクラス（特性・ビヘイビア・アイテム固有の文言）</li>
 *   <li>{@link Translatable} 付きの {@code public static final String} キー（{@link #scanTranslatableFields}）</li>
 * </ul>
 */
public class LunexLanguageProvider extends LanguageProvider {

    private final String locale;

    public LunexLanguageProvider(PackOutput output, String locale) {
        super(output, Lunex.MODID, locale);
        this.locale = locale;
    }

    /** MOD バスの {@link GatherDataEvent} から呼ぶ。 */
    public static void gatherData(GatherDataEvent event) {
        DataGenerator generator = event.getGenerator();
        PackOutput packOutput = generator.getPackOutput();

        // クライアント側のデータ生成が有効な場合に追加
        if (event.includeClient()) {
            generator.addProvider(true, new LunexLanguageProvider(packOutput, "ja_jp"));
            generator.addProvider(true, new LunexLanguageProvider(packOutput, "en_us"));
        }
    }

    @Override
    protected void addTranslations() {
        // 1. レジストリのアノテーションを自動収集
        scanDeferredHolders(ModRegistries.class);

        // 2. 各クラスに分散された翻訳データを収集
        ModTraits.gatherTranslations(this);
        ModBehaviors.gatherTranslations(this);

        // 3. アイテム固有、システムメッセージ等の収集
        new ARGlassesItem.Translations().gatherTranslations(this, locale);
        new InactiveBookItem.Translations().gatherTranslations(this, locale);
        new PortableScreenItem.Translations().gatherTranslations(this, locale);
        new ProgramDiskItem.Translations().gatherTranslations(this, locale);
        new TabletItem.Translations().gatherTranslations(this, locale);
        addMessages();

        scanTranslatableFields(Ownership.class);
        scanTranslatableFields(RouterBlock.class);
        scanTranslatableFields(BioPrinterTranslations.class);
    }

    /** グループ名・システムメッセージ。 */
    private void addMessages() {
        addTranslation("itemGroup.lunex", "Lunex", "Lunex");
        addTranslation("message.lunex.database_not_empty", "This database is not empty, so it was not taken apart.", "中身が入っているので、分解せずに落としました");
        addTranslation("message.lunex.program_stopped", "Program stopped.", "プログラムを停止しました");
        addTranslation("message.lunex.program_empty", "Execution Error: No program registered in Ch %s.", "実行エラー: Ch %s にはプログラムが登録されていません");
        for (WorkspaceFiles.Status s : WorkspaceFiles.Status.values()) {
            if (s != WorkspaceFiles.Status.OK) addTranslation(s.translationKey(), s.message(false), s.message(true));
        }
        for (CompressText t : CompressText.values()) addTranslation(t.key(), t.en(), t.ja());
        addTranslation("message.lunex.program_started", "Program started in Ch %s.", "Ch %s のプログラムを起動しました");
    }

    // 外部から翻訳を追加しやすくするヘルパーメソッド
    public void addTranslation(String key, String en, String ja) {
        add(key, locale.equals("ja_jp") ? ja : en);
    }

    // 指定したクラス内の @Translatable が付いた DeferredHolder をスキャンする
    public void scanDeferredHolders(Class<?> targetClass) {
        for (Field field : targetClass.getDeclaredFields()) {
            if (field.isAnnotationPresent(Translatable.class)) {
                Translatable t = field.getAnnotation(Translatable.class);
                try {
                    Object value = field.get(null);
                    if (value instanceof DeferredHolder<?, ?> holder) {
                        // "block" や "item" などを取得
                        String registryName = holder.getKey().registry().getPath();
                        if (registryName.equals("entity_type")) registryName = "entity";

                        // キーの自動生成 (例: block.lunex.programmable_machine)
                        String translationKey = registryName + "." + holder.getId().getNamespace() + "." + holder.getId().getPath();

                        // 名前を追加
                        addTranslation(translationKey, t.en(), t.ja());

                        // 説明(desc)があれば、tooltip用として追加
                        if (!t.descEn().isEmpty() && !t.descJa().isEmpty()) {
                            addTranslation("tooltip." + holder.getId().getNamespace() + "." + holder.getId().getPath() + ".desc", t.descEn(), t.descJa());
                        }
                    }
                } catch (IllegalAccessException e) {
                    Lunex.LOGGER.error("Failed to collect translation from field: {}", field.getName(), e);
                }
            }
        }
    }

    /**
     * 指定されたクラス内の @Translatable アノテーションが付与された public static final String を自動で収集します
     */
    private void scanTranslatableFields(Class<?> clazz) {
        for (Field field : clazz.getDeclaredFields()) {
            if (field.isAnnotationPresent(Translatable.class)) {
                try {
                    Translatable annotation = field.getAnnotation(Translatable.class);
                    String key = (String) field.get(null);
                    this.addTranslation(key, annotation.en(), annotation.ja());
                } catch (IllegalAccessException e) {
                    e.printStackTrace();
                }
            }
        }
    }

    // 翻訳データを各クラス自身に提出させるためのインターフェース
    public interface ITranslationGatherer {
        void gatherTranslations(LunexLanguageProvider provider, String locale);
    }

    // フィールドに付与して、英語・日本語の翻訳を直接設定できるアノテーション
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface Translatable {
        String en();

        String ja();

        String descEn() default "";

        String descJa() default "";
    }
}
