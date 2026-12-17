package dev.olympus.server.mixin;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Inspect the original sender separately from any entity selected by execute-as. */
@Mixin(CommandSourceStack.class)
public interface CommandOrigin {
    @Accessor("source")
    CommandSource olympus$origin();
}
