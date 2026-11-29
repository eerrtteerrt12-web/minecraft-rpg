package com.isekai.rpg.content;

/**
 * Design-spec channel names mapped 1:1 to TextChannel per docs/RPG-세부-설계.md §9.
 */
public enum TranslationChannel {
    VOICE_PLAYER_CHAT(TextChannel.VOICE_CHAT),
    VOICE_NPC_DIALOGUE(TextChannel.NPC_VOICE),
    TEXT_SIGN(TextChannel.SIGN),
    TEXT_BOOK_LETTER(TextChannel.BOOK),
    TEXT_ANCIENT_DEVICE(TextChannel.ANCIENT_DEVICE);

    private final TextChannel textChannel;

    TranslationChannel(TextChannel textChannel) {
        this.textChannel = textChannel;
    }

    public TextChannel toTextChannel() {
        return textChannel;
    }
}
