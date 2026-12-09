package pcd.ass03.ex1.actors

import org.apache.pekko.actor.typed.{ActorRef, Behavior}
import org.apache.pekko.actor.typed.scaladsl.Behaviors
import pcd.ass03.ex1.model.Zone

object KeypadActor:

  enum Command:
    case ArmFull(pin: String, replyTo: Option[ActorRef[String]])
    case ArmPartial(pin: String, zones: Set[Zone], replyTo: Option[ActorRef[String]])
    case NightMode(pin: String, replyTo: Option[ActorRef[String]])
    case Disarm(pin: String, replyTo: Option[ActorRef[String]])
    case RequestStatus(replyTo: Option[ActorRef[String]])
    private[actors] case WrappedResponse(response: AlarmControlUnit.Response)
    private[actors] case WrappedStateInfo(info: AlarmControlUnit.StateInfo)

  import Command.*

  private val NightModeZones: Set[Zone] = Set(Zone.PERIMETER, Zone.LIVING_AREA)

  def apply(
             keypadId: String,
             controlUnit: ActorRef[AlarmControlUnit.Command]
           ): Behavior[Command] =
    Behaviors.setup { context =>
      val responseAdapter: ActorRef[AlarmControlUnit.Response] =
        context.messageAdapter(resp => WrappedResponse(resp))

      val stateAdapter: ActorRef[AlarmControlUnit.StateInfo] =
        context.messageAdapter(info => WrappedStateInfo(info))

      def activeBehavior(pendingClient: Option[ActorRef[String]]): Behavior[Command] =
        Behaviors.receiveMessage {
          case ArmFull(pin, replyTo) =>
            context.log.info("[Keypad {}] Requesting FULL arming", keypadId)
            controlUnit ! AlarmControlUnit.Command.Arm(pin, Zone.values.toSet, responseAdapter)
            activeBehavior(replyTo)

          case ArmPartial(pin, zones, replyTo) =>
            context.log.info("[Keypad {}] Requesting PARTIAL arming on zones {}", keypadId, zones)
            controlUnit ! AlarmControlUnit.Command.Arm(pin, zones, responseAdapter)
            activeBehavior(replyTo)

          case NightMode(pin, replyTo) =>
            context.log.info("[Keypad {}] Requesting NIGHT MODE on zones {}", keypadId, NightModeZones)
            controlUnit ! AlarmControlUnit.Command.Arm(pin, NightModeZones, responseAdapter)
            activeBehavior(replyTo)

          case Disarm(pin, replyTo) =>
            context.log.info("[Keypad {}] Requesting DISARM", keypadId)
            controlUnit ! AlarmControlUnit.Command.Disarm(pin, responseAdapter)
            activeBehavior(replyTo)

          case RequestStatus(replyTo) =>
            context.log.debug("[Keypad {}] Requesting status", keypadId)
            controlUnit ! AlarmControlUnit.Command.GetState(stateAdapter)
            activeBehavior(replyTo)

          case WrappedResponse(resp) =>
            val formatted = resp match
              case AlarmControlUnit.Response.CommandAccepted(msg)  => s"[OK] $msg"
              case AlarmControlUnit.Response.CommandRejected(reason) => s"[REJECTED] $reason"
              case AlarmControlUnit.Response.InvalidOperation(msg)   => s"[INVALID] $msg"
            context.log.info("[Keypad {}] {}", keypadId, formatted)
            pendingClient.foreach(_ ! formatted)
            activeBehavior(None)

          case WrappedStateInfo(info) =>
            val zonesStr =
              if info.activeZones.isEmpty then "none"
              else info.activeZones.toSeq.map(_.toString).sorted.mkString(", ")
            val formatted =
              s"[STATUS] state=${info.state} | activeZones=[$zonesStr] | sirenActive=${info.sirenActive}"
            context.log.info("[Keypad {}] {}", keypadId, formatted)
            pendingClient.foreach(_ ! formatted)
            activeBehavior(None)
        }

      activeBehavior(None)
    }