package com.minicoze.server.knowledge.service;

import com.minicoze.server.knowledge.dto.RetrieveDTO;
import com.minicoze.server.knowledge.dto.RetrieveTestDTO;
import com.minicoze.server.knowledge.vo.RetrieveResultVO;

/** 检索（2.11 retrieve-test / 2.12 内部 retrieve）。两个入口都写 retrieve_trace。 */
public interface RetrieverService {

    RetrieveResultVO retrieveTest(String kbId, RetrieveTestDTO dto);

    RetrieveResultVO retrieve(RetrieveDTO dto);
}