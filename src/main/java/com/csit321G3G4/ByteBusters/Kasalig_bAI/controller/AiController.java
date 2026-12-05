package com.csit321G3G4.ByteBusters.Kasalig_bAI.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.GapInsightService;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.GapInsightService.GapInsights;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.GapInsightService.GapRequest;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.StudyGuideService;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.StudyGuideService.StudyGuide;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.StudyGuideService.StudyGuideRequest;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.TutorService;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.TutorService.TutorReply;
import com.csit321G3G4.ByteBusters.Kasalig_bAI.service.TutorService.TutorRequest;

/**
 * AI features, powered by Google Gemini (students only; see SecurityConfig).
 *
 *   POST /api/ai/gap-insights   { language, topics: [gap...] } -> { topics: [insight...], model }
 *   POST /api/ai/tutor          { language, topicName, lesson, gap, problem, history, message, courses }
 *                                 -> { reply, solved, gaveHint }
 *   POST /api/ai/study-guide    { language, topicId, topicName, courseName, competency, gapType, correct,
 *                                 total, weakPrerequisites, missed, sources: [{ title, text }] }
 *                                 -> { topicId, overview, studyPlan, keyPoints, workedExample,
 *                                      yourMistakes, selfCheck, remember, sourcesUsed, model }
 *
 * 503 when no Gemini key is set, 502 when Gemini fails, 429 past the hourly limit. The frontend
 * falls back to its rule-based or scripted text in every one of those cases.
 */
@RestController
@RequestMapping("/api/ai")
public class AiController {

    @Autowired
    private GapInsightService gapInsights;

    @Autowired
    private TutorService tutor;

    @PostMapping("/gap-insights")
    public GapInsights gapInsights(@AuthenticationPrincipal Jwt jwt, @RequestBody GapRequest body) {
        return gapInsights.analyze(Access.id(jwt), body);
    }

    @Autowired
    private StudyGuideService studyGuides;

    @PostMapping("/tutor")
    public TutorReply tutor(@AuthenticationPrincipal Jwt jwt, @RequestBody TutorRequest body) {
        return tutor.reply(Access.id(jwt), body);
    }

    @PostMapping("/study-guide")
    public StudyGuide studyGuide(@AuthenticationPrincipal Jwt jwt, @RequestBody StudyGuideRequest body) {
        return studyGuides.write(Access.id(jwt), body);
    }
}
