package com.dominiontrademarketing.kingdomcore.mixin.client;

import com.dominiontrademarketing.kingdomcore.anim.WarriorFx;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.ItemInHandRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ItemInHandRenderer.class)
abstract class WarriorBladeMixin {
    // Both perspectives reach this point after arm, item, and Player Animator transforms.
    @Inject(method = "renderItem", at = @At("HEAD"))
    private void kingdom_core$sampleBlade(LivingEntity actor, ItemStack item, ItemDisplayContext view,
            boolean left, PoseStack poses, MultiBufferSource buffers, int light, CallbackInfo ci) {
        WarriorFx.sample(actor,item,view,left,poses,buffers);
    }
}
