package com.nishiyu.lunex.common.datagen;

import com.nishiyu.lunex.common.Lunex;
import com.nishiyu.lunex.common.registry.LunexRegistries;
import com.nishiyu.lunex.bio.entity.CustomBehaviorRegistry;
import com.nishiyu.lunex.bio.entity.traits.ModTraits;
import com.nishiyu.lunex.common.item.ARGlassesItem;
import com.nishiyu.lunex.common.item.InactiveBookItem;
import com.nishiyu.lunex.common.item.PortableScreenItem;
import com.nishiyu.lunex.common.item.ProgramDiskItem;
import com.nishiyu.lunex.common.item.TabletItem;
import net.minecraft.data.PackOutput;

import java.lang.reflect.Field;

public class ModLanguageProviderJaJp extends AutoLanguageProvider {

    public ModLanguageProviderJaJp(PackOutput output) {
        super(output, "ja_jp");
    }

    @Override
    protected void addTranslations() {
        // 1. Lunexクラス内のアノテーションを自動収集
        LunexRegistries.HOLDER_CLASSES.forEach(this::scanDeferredHolders);

        // 2. 各クラスに分散された翻訳データを収集
        new ModTraits().gatherTranslations(this, "ja_jp");
        new CustomBehaviorRegistry().gatherTranslations(this, "ja_jp");

        // 3. アイテム固有、システムメッセージ等の収集
        new ARGlassesItem.Translations().gatherTranslations(this, "ja_jp");
        new InactiveBookItem.Translations().gatherTranslations(this, "ja_jp");
        new PortableScreenItem.Translations().gatherTranslations(this, "ja_jp");
        new ProgramDiskItem.Translations().gatherTranslations(this, "ja_jp");
        new TabletItem.Translations().gatherTranslations(this, "ja_jp");
        new ModMessages().gatherTranslations(this, "ja_jp");

        scanTranslatableFields(com.nishiyu.lunex.machine.block.RouterBlock.class);
        scanTranslatableFields(com.nishiyu.lunex.bio.menu.bioprinter.BioPrinterTranslations.class);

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
}