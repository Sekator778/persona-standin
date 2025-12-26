package io.github.sekator778.personastandin.util;

import it.tdlight.jni.TdApi;

/**
 * Utility class for common message operations
 */
public final class MessageUtils {
    
    private MessageUtils() {
        // Utility class - prevent instantiation
    }
    
    /**
     * Extracts text content from TdApi.Message, including captions from media messages
     * 
     * @param message The Telegram message
     * @return The text content or empty string if no text available
     */
    public static String extractMessageText(TdApi.Message message) {
        if (message.content instanceof TdApi.MessageText textContent) {
            return textContent.text.text;
        }
        
        // Check for caption in media messages
        TdApi.FormattedText caption = null;
        switch (message.content) {
            case TdApi.MessagePhoto photo -> caption = photo.caption;
            case TdApi.MessageVideo video -> caption = video.caption;
            case TdApi.MessageAnimation animation -> caption = animation.caption;
            case TdApi.MessageAudio audio -> caption = audio.caption;
            case TdApi.MessageDocument document -> caption = document.caption;
            case TdApi.MessageVoiceNote voice -> caption = voice.caption;
            case TdApi.MessageVideoNote videoNote -> caption = null; // Video notes don't have captions
            case TdApi.MessageSticker sticker -> caption = null; // Stickers don't have captions
            default -> {}
        }
        
        return caption != null ? caption.text : "";
    }
}