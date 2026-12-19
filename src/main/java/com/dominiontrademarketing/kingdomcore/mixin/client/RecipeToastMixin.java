package com.dominiontrademarketing.kingdomcore.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;

/**
 * No vanilla "New Recipes Unlocked! Check your recipe book" pop-ups (audit 2026-12-19): our own crafting goes through
 * NPCs and stations, so the toast just covers the top right corner (where Kingdom Core's own notices show).
 */
@Mixin(ToastComponent.class)
public abstract class RecipeToastMixin {
    @Inject(method = "addToast", at = @At("HEAD"), cancellable = true)
    private void kingdomCore$noRecipeToast(Toast toast, CallbackInfo ci) {
        if (toast instanceof RecipeToast) ci.cancel();
    }
}
