package com.example.heartlink.match.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record MatchCursorPageResponse(List<MatchResponse> items,
                                      int limit,
                                      @JsonProperty("next_cursor") String nextCursor,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Long total) {
}
