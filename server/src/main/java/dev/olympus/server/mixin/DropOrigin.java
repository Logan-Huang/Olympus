package dev.olympus.server.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.UUID;

/** Veto-only ownership checks even when a thrower has left the server. */
@Mixin(ItemEntity.class)
public interface DropOrigin {
    @Accessor("thrower") EntityReference<Entity> olympus$thrower();
    @Accessor("target") UUID olympus$target();
}
