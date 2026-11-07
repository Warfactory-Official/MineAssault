package com.wf.mineassault.soldier;

import com.wf.wflib.soldier.api.Soldiers;
import net.minecraft.network.chat.Component;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Right-click a block to put a soldier of this side there. */
public final class SoldierEggItem extends Item {
    private final SoldierSides.Side side;

    public SoldierEggItem(SoldierSides.Side side, Properties properties) {
        super(properties);
        this.side = side;
    }

    public SoldierSides.Side side() {
        return side;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        if (!(level instanceof ServerLevel server)) return InteractionResult.SUCCESS;
        BlockPos clicked = context.getClickedPos();
        Direction face = context.getClickedFace();
        BlockPos at = level.getBlockState(clicked).getCollisionShape(level, clicked).isEmpty() ? clicked : clicked.relative(face);
        Vec3 feet = Vec3.atBottomCenterOf(at);
        ServerPlayer user = context.getPlayer() instanceof ServerPlayer p ? p : null;
        if (!level.noCollision(new AABB(feet.x - 0.3, feet.y, feet.z - 0.3, feet.x + 0.3, feet.y + 1.8, feet.z + 0.3))) {
            tell(user, "item.mineassault.soldier_egg.blocked");
            return InteractionResult.FAIL;
        }
        // a friendly looks where its owner does, an enemy looks back at them
        float yaw = user == null ? 0 : user.getYRot() + (side.huntsPlayers() ? 180 : 0);
        var spec = side.spec();
        if (spec == null || Soldiers.spawn(server, feet, yaw, spec, user) == null) {
            tell(user, "item.mineassault.soldier_egg.cannot_spawn");
            return InteractionResult.FAIL;
        }
        context.getItemInHand().consume(1, user);
        level.gameEvent(user, GameEvent.ENTITY_PLACE, clicked);
        return InteractionResult.CONSUME;
    }

    private static void tell(ServerPlayer user, String key) {
        if (user != null) user.displayClientMessage(Component.translatable(key, Soldiers.CAP), true);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable(getDescriptionId() + ".tooltip"));
    }
}
