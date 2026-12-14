package com.wf.mineassault.gun.debug;

import com.wf.gemrender.direct.ArmorAppearance;
import com.wf.gemrender.direct.ArmorAppearances;
import com.wf.gemrender.direct.EntityAppearance;
import com.wf.gemrender.direct.EntityAppearances;
import com.wf.gemrender.direct.LayerRig;
import com.wf.gemrender.direct.PartRig;
import com.wf.gemrender.direct.TextureSlots;
import com.wf.gemrender.gltf.GemRenderGltfModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4fc;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import com.wf.wflib.platform.ids.Ids;

/**
 * GemRender vanilla parity fixture: pig and iron armour drawn by GemRender from their own vanilla layers, to diff against
 * vanilla. Off unless {@code -D}{@value #PROPERTY}{@code =true}.
 */
public final class GemRenderParity {
    public static final String PROPERTY = "mineassault.gemrenderParity";
    private static final ResourceLocation IRON_1 = Ids.withDefaultNamespace("textures/models/armor/iron_layer_1.png");
    private static final ResourceLocation IRON_2 = Ids.withDefaultNamespace("textures/models/armor/iron_layer_2.png");

    private GemRenderParity() {
    }

    /** Client setup. */
    public static void register() {
        if (!Boolean.getBoolean(PROPERTY)) {
            return;
        }
        EntityAppearances.register(EntityType.PIG,
                EntityAppearance.parts(LayerRig.supplier(ModelLayers.PIG, "skin"), PartRig.BY_NAME));
        Map<EquipmentSlot, Supplier<@Nullable GemRenderGltfModel>> models = new EnumMap<>(EquipmentSlot.class);
        models.put(EquipmentSlot.HEAD, piece(ModelLayers.PLAYER_OUTER_ARMOR, "head"));
        models.put(EquipmentSlot.CHEST, piece(ModelLayers.PLAYER_OUTER_ARMOR, "body", "right_arm", "left_arm"));
        models.put(EquipmentSlot.LEGS, piece(ModelLayers.PLAYER_INNER_ARMOR, "body", "right_leg", "left_leg"));
        models.put(EquipmentSlot.FEET, piece(ModelLayers.PLAYER_OUTER_ARMOR, "right_leg", "left_leg"));
        ArmorAppearance iron = new ArmorAppearance() {
            @Nullable
            @Override
            public GemRenderGltfModel model(@Nullable LivingEntity entity, ItemStack stack, EquipmentSlot slot) {
                Supplier<GemRenderGltfModel> model = models.get(slot);
                return model == null ? null : model.get();
            }

            @Override
            public TextureSlots slots(@Nullable LivingEntity entity, ItemStack stack, EquipmentSlot slot) {
                return TextureSlots.all(slot == EquipmentSlot.LEGS ? IRON_2 : IRON_1);
            }

            @Override
            public Matrix4fc space() {
                return MODEL;
            }
        };
        ArmorAppearances.register(Items.IRON_HELMET, iron);
        ArmorAppearances.register(Items.IRON_CHESTPLATE, iron);
        ArmorAppearances.register(Items.IRON_LEGGINGS, iron);
        ArmorAppearances.register(Items.IRON_BOOTS, iron);
    }

    private static Supplier<@Nullable GemRenderGltfModel> piece(ModelLayerLocation layer, String... roots) {
        return LayerRig.supplier(layer, List.of("armor", ArmorAppearance.TRIM_SLOT), Set.of(roots));
    }
}
