package pcd.ass03.ex1.actors

import org.apache.pekko.actor.typed.Behavior
import org.apache.pekko.actor.typed.scaladsl.{ActorContext, Behaviors}

object SirenActor:

  enum Command:
    case Activate(reason: String)
    case Deactivate()

  import Command.*

  def apply(): Behavior[Command] =
    Behaviors.setup { context =>
      idle(context)
    }

  private def idle(context: ActorContext[Command]): Behavior[Command] =
    Behaviors.receiveMessage {
      case Activate(reason) =>
        context.log.warn("SIREN ACTIVATED! Reason: {}", reason)
        ringing(context, reason)
      case Deactivate() =>
        context.log.debug("Siren already idle; ignoring Deactivate")
        Behaviors.same
    }

  private def ringing(context: ActorContext[Command], activeReason: String): Behavior[Command] =
    Behaviors.receiveMessage {
      case Activate(reason) =>
        context.log.warn("Siren already ringing (active reason: '{}'); new trigger: '{}'", activeReason, reason)
        Behaviors.same
      case Deactivate() =>
        context.log.info("Siren deactivated (was ringing for: '{}')", activeReason)
        idle(context)
    }