package com.system.url_shortner.entity;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.springframework.data.cassandra.core.mapping.Column;
import org.springframework.data.cassandra.core.mapping.PrimaryKey;
import org.springframework.data.cassandra.core.mapping.Table;

import java.util.UUID;

@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@Table("owner")
public class Owner {
    @PrimaryKey("user_id")
    private UUID userId;

    private String name;

    private String email;

    @Column("password_hash")
    private String passwordHash;
}
