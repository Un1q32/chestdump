package dg4l.chestutils;

import dg4l.chestutils.modules.BedLogger;
import dg4l.chestutils.modules.ChestDropper;
import dg4l.chestutils.modules.ChestStealer;
import dg4l.chestutils.modules.ContainerPreview;
import meteordevelopment.meteorclient.addons.MeteorAddon;
import meteordevelopment.meteorclient.systems.modules.Category;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.DisplayItemUtils;
import net.minecraft.world.item.Items;

public class ChestUtils extends MeteorAddon {
    public static final Category CATEGORY = new Category("ChestUtils", () -> DisplayItemUtils.toStack(Items.CHEST));

    @Override
    public void onInitialize() {
        Modules modules = Modules.get();
        modules.add(new BedLogger());
        modules.add(new ChestDropper());
        modules.add(new ChestStealer());
        modules.add(new ContainerPreview());
    }

    @Override
    public void onRegisterCategories() {
        Modules.registerCategory(CATEGORY);
    }

    @Override
    public String getPackage() {
        return "dg4l.chestutils";
    }
}

