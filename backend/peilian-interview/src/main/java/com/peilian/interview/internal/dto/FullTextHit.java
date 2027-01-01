package com.peilian.interview.internal.dto;

/** MySQL 全文检索命中（MATCH AGAINST 相关度分值，降序）。 */
public class FullTextHit {

    private Long id;
    private Double score;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Double getScore() {
        return score;
    }

    public void setScore(Double score) {
        this.score = score;
    }
}
