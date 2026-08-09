package watchroo.data

import io.circe.Decoder

final case class RegistryEntry(
  pid: Int,
  sessionId: String,
  cwd: String,
  startedAt: Long,
  version: Option[String],
  kind: Option[String],
  entrypoint: Option[String],
  name: Option[String]
) derives Decoder

final case class SubagentMeta(
  agentType: Option[String],
  description: Option[String],
  toolUseId: Option[String],
  spawnDepth: Option[Int]
) derives Decoder

object RegistryCodecs {
  def decodeRegistryEntry(json: String): Either[String, RegistryEntry] =
    io.circe.parser.decode[RegistryEntry](json).left.map(_.getMessage)

  def decodeSubagentMeta(json: String): Either[String, SubagentMeta] =
    io.circe.parser.decode[SubagentMeta](json).left.map(_.getMessage)
}
