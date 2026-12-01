public class Launcher {
    public static void main(String[] args) {
        if (args.length == 2 && "--training-replay".equals(args[0])) {
            com.ycom.training.TrainingReplayViewer.open(args[1]);
            return;
        }
        com.ycom.app.GameApp.main(args);
    }
}
