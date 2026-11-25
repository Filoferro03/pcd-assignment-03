package pcd.ass03.ex1.actors;

import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.ActorContext;
import org.apache.pekko.actor.typed.javadsl.Behaviors;

public class SirenActor {

    public sealed interface Command permits Activate, Deactivate {}

    public record Activate(String reason) implements Command {}
    public record Deactivate() implements Command {}

    public static Behavior<Command> create() {
        return Behaviors.setup(SirenActor::idle);
    }

    private static Behavior<Command> idle(ActorContext<Command> context) {
        return Behaviors.receive(Command.class)
                .onMessage(Activate.class, msg -> {
                    context.getLog().warn("[SIREN] ALARM ACTIVATED! Reason: {}", msg.reason());
                    return ringing(context);
                })
                .onMessage(Deactivate.class, msg -> {
                    context.getLog().debug("[SIREN] Already inactive.");
                    return Behaviors.same();
                })
                .build();
    }

    private static Behavior<Command> ringing(ActorContext<Command> context) {
        return Behaviors.receive(Command.class)
                .onMessage(Activate.class, msg -> {
                    context.getLog().debug("[SIREN] Already ringing.");
                    return Behaviors.same();
                })
                .onMessage(Deactivate.class, msg -> {
                    context.getLog().info("[SIREN] Alarm deactivated.");
                    return idle(context);
                })
                .build();
    }
}