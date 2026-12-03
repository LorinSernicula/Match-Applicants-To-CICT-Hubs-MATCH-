package ui;

import engine.MatchingEngine;
import engine.WaitlistManager;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import model.Applicant;
import model.ChoiceResult;
import model.MatchResult;
import model.Program;
import model.RankedProgram;
import model.Trait;
import repository.ApplicantRepository;

public class DialogUI {

    private static final String TITLE = "MATCH: Match Applicants to CICT";
    private static final double MIN_SCORE = 0.0;
    private static final double MAX_SCORE = 100.0;   // placeholder: adjust to the real CICT scale

    /** Thrown when the user presses Cancel or closes a dialog mid-registration. */
    private static class CancelledException extends RuntimeException { }

    private final ApplicantRepository repo;
    private final MatchingEngine engine;
    private final WaitlistManager waitlists;
    private final InputValidator validator;

    public DialogUI(ApplicantRepository repo, MatchingEngine engine,
                    WaitlistManager waitlists, InputValidator validator) {
        this.repo = repo;
        this.engine = engine;
        this.waitlists = waitlists;
        this.validator = validator;
    }

    // ---------------- main loop ----------------

    public void run() {
        String[] options = {"Register applicant", "View applicant result",
                            "List applicants", "View waitlists", "Exit"};
        boolean running = true;
        while (running) {
            int choice = JOptionPane.showOptionDialog(null,
                    "What would you like to do?", TITLE,
                    JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
                    null, options, options[0]);
            switch (choice) {
                case 0 -> registerApplicant();
                case 1 -> viewResult();
                case 2 -> listApplicants();
                case 3 -> viewWaitlists();
                default -> running = false;   // Exit button or window closed
            }
        }
        info("Goodbye!");
    }

    // ---------------- menu actions ----------------

    private void registerApplicant() {
        try {
            String number = askApplicantNumber();
            String last = askName("Last name:");
            String first = askName("First name:");
            String middle = askMiddleInitial();
            List<Trait> traits = askTraits();
            List<Program> programs = askPrograms();
            double score = askScore();

            Applicant applicant = new Applicant(number, last, first, middle);
            for (Trait t : traits) {
                applicant.addTrait(t);
            }
            for (Program p : programs) {
                applicant.addEligibleProgram(p);
            }
            applicant.setCictScore(score);

            repo.save(applicant);

            MatchResult result = engine.process(applicant);
            repo.saveResult(result);
            showText("Result", buildResultText(result));
        } catch (CancelledException e) {
            info("Registration cancelled.");
        }
    }

    private void viewResult() {
        try {
            String number = prompt("Applicant no.:");
            MatchResult result = repo.getResult(number).orElse(null);
            if (result == null) {
                error("No result found for applicant " + number + ".");
                return;
            }
            showText("Result", buildResultText(result));
        } catch (CancelledException ignored) {
            // user backed out, nothing to do
        }
    }

    private void listApplicants() {
        Collection<Applicant> all = repo.getAll();
        if (all.isEmpty()) {
            info("No applicants yet.");
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (Applicant a : all) {
            sb.append(String.format("%-12s %-30s score: %.2f\n",
                    a.getApplicantNumber(), a.getFullName(), a.getCictScore()));
        }
        showText("Applicants", sb.toString());
    }

    private void viewWaitlists() {
        StringBuilder sb = new StringBuilder();
        for (Program p : Program.values()) {
            List<Applicant> list = waitlists.getWaitlist(p);
            sb.append(p).append(" (").append(list.size()).append(" waitlisted)\n");
            int rank = 1;
            for (Applicant a : list) {
                sb.append(String.format("  %d. %s - %s (score %.2f)\n",
                        rank++, a.getApplicantNumber(), a.getFullName(), a.getCictScore()));
            }
            sb.append('\n');
        }
        showText("Waitlists", sb.toString());
    }

    // ---------------- input helpers ----------------

    private String askApplicantNumber() {
        while (true) {
            String number = prompt("Applicant no.:");
            if (!validator.isValidApplicantNumber(number)) {
                error("Invalid applicant number format.");
            } else if (repo.exists(number)) {
                error("That applicant number already exists.");
            } else {
                return number;
            }
        }
    }

    private String askName(String label) {
        while (true) {
            String s = prompt(label);
            if (!s.isEmpty() && s.matches("[A-Za-z .'-]+")) {
                return s;
            }
            error("Please enter a valid name (letters only).");
        }
    }

    private String askMiddleInitial() {
        while (true) {
            String s = prompt("Middle initial (leave blank if none):");
            if (s.isEmpty()) {
                return "";
            }
            if (s.length() == 1 && Character.isLetter(s.charAt(0))) {
                return s.toUpperCase();
            }
            error("Enter a single letter.");
        }
    }

    /** Checkbox list of traits. Ticking none is allowed. */
    private List<Trait> askTraits() {
        Trait[] all = Trait.values();
        JPanel panel = new JPanel(new GridLayout(0, 1, 0, 4));
        panel.add(new JLabel("Select the traits that describe you:"));
        JCheckBox[] boxes = new JCheckBox[all.length];
        for (int i = 0; i < all.length; i++) {
            boxes[i] = new JCheckBox(all[i].getDisplayName());
            panel.add(boxes[i]);
        }

        int answer = JOptionPane.showConfirmDialog(null, panel, TITLE,
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (answer != JOptionPane.OK_OPTION) {
            throw new CancelledException();
        }

        List<Trait> chosen = new ArrayList<>();
        for (int i = 0; i < all.length; i++) {
            if (boxes[i].isSelected()) {
                chosen.add(all[i]);
            }
        }
        return chosen;
    }

    /**
     * One drop-down per preference rank (1st choice, 2nd choice, ...).
     * Drop-downs keep the order, which tick boxes cannot. At least one is required.
     */
    private List<Program> askPrograms() {
        Program[] all = Program.values();

        String[] labels = new String[all.length + 1];
        labels[0] = "(none)";
        for (int i = 0; i < all.length; i++) {
            labels[i + 1] = all[i] + " - " + all[i].getFullName();
        }

        JPanel panel = new JPanel(new GridLayout(0, 2, 8, 6));
        List<JComboBox<String>> combos = new ArrayList<>();
        for (int i = 0; i < all.length; i++) {
            JComboBox<String> combo = new JComboBox<>(labels);
            combos.add(combo);
            panel.add(new JLabel("Choice " + (i + 1) + ":"));
            panel.add(combo);
        }

        // Same panel is reused on every retry, so selections are kept after an error.
        while (true) {
            int answer = JOptionPane.showConfirmDialog(null, panel,
                    "Programs you are applying to (in order of preference)",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (answer != JOptionPane.OK_OPTION) {
                throw new CancelledException();
            }

            List<Program> chosen = new ArrayList<>();
            boolean duplicate = false;
            for (JComboBox<String> combo : combos) {
                int index = combo.getSelectedIndex();
                if (index == 0) {
                    continue;
                }
                Program p = all[index - 1];
                if (chosen.contains(p)) {
                    duplicate = true;
                } else {
                    chosen.add(p);
                }
            }

            if (duplicate) {
                error("You picked the same program more than once.");
            } else if (chosen.isEmpty()) {
                error("Pick at least one program.");
            } else {
                return chosen;
            }
        }
    }

    private double askScore() {
        while (true) {
            String s = prompt(String.format("CICT score (%.0f-%.0f):", MIN_SCORE, MAX_SCORE));
            try {
                double score = Double.parseDouble(s);
                if (score >= MIN_SCORE && score <= MAX_SCORE) {
                    return score;
                }
            } catch (NumberFormatException ignored) {
                // fall through to the error message
            }
            error("Enter a number between " + (int) MIN_SCORE + " and " + (int) MAX_SCORE + ".");
        }
    }

    // ---------------- output ----------------

    private String buildResultText(MatchResult r) {
        Applicant a = r.getApplicant();
        StringBuilder sb = new StringBuilder();

        sb.append(String.format("Applicant: %s - %s\n", a.getApplicantNumber(), a.getFullName()));
        sb.append(String.format("CICT score: %.2f\n", a.getCictScore()));
        sb.append("Outcome:   ").append(r.getOutcome()).append('\n');

        RankedProgram top = r.getRecommendedProgram();
        if (top != null) {
            sb.append("Top program: ").append(top.getProgram())
              .append(" - ").append(top.getProgram().getFullName()).append('\n');
        }

        List<RankedProgram> ranked = r.getRankedPrograms();
        if (!ranked.isEmpty()) {
            sb.append("\nProgram ranking:\n");
            int rank = 1;
            for (RankedProgram rp : ranked) {
                sb.append(String.format("  %d. %-6s total: %.2f (core: %.2f, aligned: %.2f)\n",
                        rank++, rp.getProgram(), rp.getTotalScore(),
                        rp.getCorePriorityScore(), rp.getTraitAlignmentScore()));
            }
        }

        List<ChoiceResult> choices = r.getChoiceResults();
        if (!choices.isEmpty()) {
            sb.append("\nPer-program result:\n");
            for (ChoiceResult c : choices) {
                sb.append(String.format("  %d. %-6s %-38s %s\n",
                        c.getChoiceNumber(), c.getProgram(), c.getStatus(),
                        c.getMessage() == null ? "" : c.getMessage()));
            }
        }
        return sb.toString();
    }

    // ---------------- dialog helpers ----------------

    /** Text input. Cancel or closing the dialog throws CancelledException. */
    private String prompt(String message) {
        String s = JOptionPane.showInputDialog(null, message, TITLE, JOptionPane.QUESTION_MESSAGE);
        if (s == null) {
            throw new CancelledException();
        }
        return s.trim();
    }

    /** Monospaced, scrollable text so the aligned columns line up. */
    private void showText(String title, String text) {
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        area.setCaretPosition(0);

        JScrollPane scroll = new JScrollPane(area);
        scroll.setPreferredSize(new Dimension(640, 360));
        JOptionPane.showMessageDialog(null, scroll, title, JOptionPane.PLAIN_MESSAGE);
    }

    private void info(String message) {
        JOptionPane.showMessageDialog(null, message, TITLE, JOptionPane.INFORMATION_MESSAGE);
    }

    private void error(String message) {
        JOptionPane.showMessageDialog(null, message, TITLE, JOptionPane.ERROR_MESSAGE);
    }
}