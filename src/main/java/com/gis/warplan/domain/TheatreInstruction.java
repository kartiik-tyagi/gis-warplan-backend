package com.gis.warplan.domain;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

@Entity
@Table(name = "theatre_instruction")
@Getter
@Setter
public class TheatreInstruction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private Long gameId;

    @Column(nullable = false)
    private Long scenarioId;

    @Column(nullable = false)
    private Long sideId;

    @Column(nullable = false, length = 120)
    private String theatrePlayingNodeId;

    @Column(nullable = false, length = 200)
    private String theatreLabel;

    /** Direct-child playing nodes this instruction is addressed to: [{playingNodeId, label}]. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<Map<String, Object>> addressees = new ArrayList<>();

    private LocalDateTime issueDateTime;

    @Column(columnDefinition = "text")
    private String missionStatement;

    @Column(columnDefinition = "text")
    private String coordInstructions;

    @Column(columnDefinition = "text")
    private String specialInstructions;

    @Column(columnDefinition = "text")
    private String remarks;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    private Long createdBy;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
