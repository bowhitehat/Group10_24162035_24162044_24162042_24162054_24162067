package vn.edu.course.helloworld;

import androidx.room.Entity;

@Entity(tableName = "conversation_ui_state",
        primaryKeys = {"accountId", "conversationId"})
public class ConversationUiState {
    public long accountId;
    public long conversationId;
    public String historySession;
    public String draftText;
    public int cursorStart;
    public int cursorEnd;
    public long anchorMessageId;
    public int anchorOffset;
    public boolean atBottom = true;
}
