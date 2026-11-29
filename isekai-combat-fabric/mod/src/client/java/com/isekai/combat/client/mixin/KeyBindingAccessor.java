package com.isekai.combat.client.mixin;

import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(KeyBinding.class)
public interface KeyBindingAccessor {
    @Accessor("KEY_TO_BINDINGS")
    static Map<InputUtil.Key, KeyBinding> isekai$keyToBindings() { throw new AssertionError(); }

    @Accessor("KEYS_BY_ID")
    static Map<String, KeyBinding> isekai$keysById() { throw new AssertionError(); }

    @Accessor("boundKey")
    InputUtil.Key isekai$boundKey();
}
