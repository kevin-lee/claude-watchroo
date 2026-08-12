package watchroo

/** Sanitized single-line transcript fixtures matching the schema verified on Claude Code 2.1.226. Kept as string
  * constants so tests need no resource loading on Scala Native.
  */
object Fixtures {

  val assistantWithToolUse: String =
    """{"type":"assistant","uuid":"uuid-a1","parentUuid":"uuid-p0","requestId":"req-1","timestamp":"2026-08-08T10:00:00.000Z","isSidechain":false,"cwd":"/tmp/sample","sessionId":"11111111-1111-1111-1111-111111111111","version":"2.1.226","message":{"id":"msg-1","role":"assistant","model":"claude-fable-5","content":[{"type":"text","text":"Let me check."},{"type":"tool_use","id":"toolu_001","name":"Bash","input":{"command":"ls"}}],"usage":{"input_tokens":100,"output_tokens":50,"cache_creation_input_tokens":200,"cache_read_input_tokens":1000,"service_tier":"standard","cache_creation":{"ephemeral_1h_input_tokens":200,"ephemeral_5m_input_tokens":0},"server_tool_use":{"web_search_requests":0}}}}"""

  /** Same API response as [[assistantWithToolUse]] split into a second line: same requestId / message.id / usage,
    * different uuid.
    */
  val assistantDuplicateTwin: String =
    """{"type":"assistant","uuid":"uuid-a2","parentUuid":"uuid-a1","requestId":"req-1","timestamp":"2026-08-08T10:00:01.000Z","isSidechain":false,"message":{"id":"msg-1","role":"assistant","model":"claude-fable-5","content":[{"type":"text","text":"Continuing."}],"usage":{"input_tokens":100,"output_tokens":50,"cache_creation_input_tokens":200,"cache_read_input_tokens":1000,"service_tier":"standard"}}}"""

  val userToolResult: String =
    """{"type":"user","uuid":"uuid-u1","timestamp":"2026-08-08T10:00:02.000Z","isSidechain":false,"message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"toolu_001","content":"ok"}]},"toolUseResult":{"stdout":"ok","stderr":"","interrupted":false}}"""

  val userStringContent: String =
    """{"type":"user","uuid":"uuid-u2","timestamp":"2026-08-08T10:00:03.000Z","message":{"role":"user","content":"hello there"}}"""

  val userMetaText: String =
    """{"type":"user","uuid":"uuid-u3","timestamp":"2026-08-08T10:00:04.000Z","isMeta":true,"message":{"role":"user","content":[{"type":"text","text":"meta reminder"}]}}"""

  val aiTitle: String =
    """{"type":"ai-title","aiTitle":"Fix the tailer","leafUuid":null}"""

  val customTitle: String =
    """{"type":"custom-title","customTitle":"My session"}"""

  val lastPrompt: String =
    """{"type":"last-prompt","lastPrompt":"do the thing","leafUuid":null}"""

  val modeNormal: String =
    """{"type":"mode","mode":"normal"}"""

  val queueEnqueue: String =
    """{"type":"queue-operation","operation":"enqueue","timestamp":"2026-08-08T10:00:05.000Z"}"""

  val queueDequeue: String =
    """{"type":"queue-operation","operation":"dequeue","timestamp":"2026-08-08T10:00:06.000Z"}"""

  val queueUnknownOperation: String =
    """{"type":"queue-operation","operation":"reorder","timestamp":"2026-08-08T10:00:06.500Z"}"""

  val unknownType: String =
    """{"type":"file-history-snapshot","messageId":"m-1","snapshot":{"foo":1},"isSnapshotUpdate":false}"""

  val userMultilineContent: String =
    """{"type":"user","uuid":"uuid-u4","timestamp":"2026-08-08T10:00:07.000Z","message":{"role":"user","content":"hello\nthere\n\n## C heading"}}"""

  val malformed: String =
    """{"type":"assistant","message":{"id":"msg-x","role":"assistant""""
}
