package net.vulkanmod.interfaces;

/** What a post-processing pass needs to know about its effect. */
public interface PostEffect {
   /** Whether the effect samples the pass's input, and so keeps the order of that image's rows. */
   boolean actinium$readsInput();
}
