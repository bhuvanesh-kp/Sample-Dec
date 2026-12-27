package com.system.url_shortner.entity;

import lombok.NoArgsConstructor;
import org.springframework.data.cassandra.core.mapping.Table;

import java.util.UUID;

@NoArgsConstructor
@Table("owner")
public class Owner {
    private UUID userId;

    private String name;

    private String email;

    private String password;
}
