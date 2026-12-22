package com.kerneldb.model;

/** One projected result row from an INNER/OUTER/CROSS join. Null enrollment IDs represent unmatched rows. */
public record JoinedEnrollment(Integer enrollmentId, String studentName, String courseTitle,
                               String semester, String grade) { }
