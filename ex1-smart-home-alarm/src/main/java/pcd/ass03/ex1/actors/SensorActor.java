package pcd.ass03.ex1.actors;

import org.apache.pekko.actor.typed.ActorRef;
import org.apache.pekko.actor.typed.Behavior;
import org.apache.pekko.actor.typed.javadsl.Behaviors;
import pcd.ass03.ex1.model.SensorType;
import pcd.ass03.ex1.model.Zone;

public class SensorActor {

    public sealed interface Command permits Trigger {}

    public record Trigger() implements Command {}

    public static Behavior<Command> create(
            String sensorId,
            SensorType type,
            Zone zone,
            ActorRef<AlarmControlUnit.Command> controlUnit
    ) {
        return Behaviors.setup(context ->
                Behaviors.receive(Command.class)
                        .onMessage(Trigger.class, msg -> {
                            context.getLog().info("[SENSOR {}] Event detected ({} - {}). Notifying control unit.",
                                    sensorId, type, zone);
                            controlUnit.tell(new AlarmControlUnit.SensorTriggered(sensorId, type, zone));
                            return Behaviors.same();
                        })
                        .build()
        );
    }
}