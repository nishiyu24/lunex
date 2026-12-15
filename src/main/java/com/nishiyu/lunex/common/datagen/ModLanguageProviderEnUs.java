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

public class ModLanguageProviderEnUs extends AutoLanguageProvider {

    public ModLanguageProviderEnUs(PackOutput output) {
        super(output, "en_us");
    }

    @Override
    protected void addTranslations() {
        LunexRegistries.HOLDER_CLASSES.forEach(this::scanDeferredHolders);

        new ModTraits().gatherTranslations(this, "en_us");
        new CustomBehaviorRegistry().gatherTranslations(this, "en_us");

        new ARGlassesItem.Translations().gatherTranslations(this, "en_us");
        new InactiveBookItem.Translations().gatherTranslations(this, "en_us");
        new PortableScreenItem.Translations().gatherTranslations(this, "en_us");
        new ProgramDiskItem.Translations().gatherTranslations(this, "en_us");
        new TabletItem.Translations().gatherTranslations(this, "en_us");
        new ModMessages().gatherTranslations(this, "en_us");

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