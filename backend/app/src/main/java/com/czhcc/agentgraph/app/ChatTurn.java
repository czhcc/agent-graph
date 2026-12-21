package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ag_chat_turn")
class ChatTurn {
    @Id UUID id;
    UUID chatId;
    int turnNumber;
    @Column(columnDefinition = "text") String question;
    @Column(columnDefinition = "text") String answer;
    @Column(length = 24) String mode;
    @Column(length = 16) String status;
    @Column(columnDefinition = "text") String intermediate;
    @Column(length = 48) String waitingNode;
    int contextSize;
    @Column(columnDefinition = "text") String trace;
    long elapsedMs;
    Instant createdAt;
    Instant updatedAt;

    protected ChatTurn() {}

    ChatTurn(Chat chat, String input, String mode, int contextSize) {
        id = UUID.randomUUID();
        chatId = chat.id;
        turnNumber = ++chat.turnCount;
        question = input;
        answer = "";
        status = "RUNNING";
        trace = "[]";
        this.mode = mode;
        this.contextSize = contextSize;
        chat.updatedAt = createdAt = updatedAt = Instant.now();
    }
}
