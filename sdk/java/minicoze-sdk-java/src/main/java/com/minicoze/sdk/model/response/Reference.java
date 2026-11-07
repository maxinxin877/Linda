package com.minicoze.sdk.model.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Reference(Integer index,
                        String docName,
                        String chunkId,
                        Double score,
                        String snippet) {
}
