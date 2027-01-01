package com.peilian.resume.api;

/**
 * 目标岗位快照（供 peilian-interview 出题使用，W2-04）。
 */
public record JobTargetView(Long id,
                            String title,
                            String jdText) {
}
