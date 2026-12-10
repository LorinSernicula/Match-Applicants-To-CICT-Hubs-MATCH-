package ui;

import engine.MatchingEngine;
import engine.WaitlistManager;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.GridLayout;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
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

    /** Thrown when the user presses Cancel or closes a single-field dialog. */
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

    /*
     * One form collects everything at once. If anything is wrong, all the
     * problems are listed together and the SAME form is shown again, so
     * nothing the user typed or ticked is lost.
     */
    private void registerApplicant() {
        RegistrationForm form = new RegistrationForm();

        while (true) {
            int answer = JOptionPane.showConfirmDialog(null, form.panel,
                    "New Applicant - " + TITLE,
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
            if (answer != JOptionPane.OK_OPTION) {
                info("Registration cancelled.");
                return;
            }

            List<String> problems = validate(form);
            if (!problems.isEmpty()) {
                error("Please fix the following:\n\n- " + String.join("\n- ", problems));
                continue;
            }

            Applicant applicant = form.toApplicant();
            repo.save(applicant);

            MatchResult result = engine.process(applicant);
            repo.saveResult(result);
            showText("Result", buildResultText(result));
            return;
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

    // ---------------- validation ----------------

    /* Checks every field and returns ALL problems found (empty list = valid). */
    private List<String> validate(RegistrationForm form) {
        List<String> problems = new ArrayList<>();

        String number = form.number();
        if (!validator.isValidApplicantNumber(number)) {
            problems.add("Applicant number has an invalid format (example: 2026-0042).");
        } else if (repo.exists(number)) {
            problems.add("Applicant number " + number + " already exists.");
        }

        if (!isValidName(form.last())) {
            problems.add("Last name is required (letters only).");
        }
        if (!isValidName(form.first())) {
            problems.add("First name is required (letters only).");
        }

        String middle = form.middle();
        if (!middle.isEmpty() && !(middle.length() == 1 && Character.isLetter(middle.charAt(0)))) {
            problems.add("Middle initial must be a single letter (or left blank).");
        }

        if (parseScore(form.scoreText()) == null) {
            problems.add(String.format("CICT score must be a number from %.0f to %.0f.",
                    MIN_SCORE, MAX_SCORE));
        }

        List<Program> choices = form.selectedPrograms();
        if (form.hasDuplicateChoice()) {
            problems.add("The same program was picked more than once.");
        } else if (choices.isEmpty()) {
            problems.add("Pick at least one program choice.");
        }

        return problems;
    }

    private boolean isValidName(String s) {
        return !s.isEmpty() && s.matches("[A-Za-z .'-]+");
    }

    /* Returns null when the text is not a number inside the allowed range. */
    private static Double parseScore(String s) {
        try {
            double score = Double.parseDouble(s);
            if (score >= MIN_SCORE && score <= MAX_SCORE) {
                return score;
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        return null;
    }

    // ---------------- the single registration form ----------------

    /*
     * All registration inputs on one panel: details, trait checkboxes, and one
     * drop-down per preference rank. Package-private so it can be tested.
     */
    static class RegistrationForm {

        final JTextField numberField = new JTextField(18);
        final JTextField lastField = new JTextField(18);
        final JTextField firstField = new JTextField(18);
        final JTextField middleField = new JTextField(3);
        final JTextField scoreField = new JTextField(8);
        final JCheckBox[] traitBoxes;
        final List<JComboBox<String>> choiceCombos = new ArrayList<>();
        final JPanel panel;

        private final Program[] programs = Program.values();
        private final Trait[] traits = Trait.values();

        RegistrationForm() {
            // --- applicant details ---
            JPanel details = new JPanel(new GridBagLayout());
            details.setBorder(BorderFactory.createTitledBorder("Applicant details"));
            addRow(details, 0, "Applicant no.:", numberField);
            addRow(details, 1, "Last name:", lastField);
            addRow(details, 2, "First name:", firstField);
            addRow(details, 3, "Middle initial (optional):", middleField);
            addRow(details, 4, String.format("CICT score (%.0f-%.0f):", MIN_SCORE, MAX_SCORE), scoreField);

            // --- trait checklist (two columns) ---
            JPanel traitPanel = new JPanel(new GridLayout(0, 2, 12, 2));
            traitPanel.setBorder(BorderFactory.createTitledBorder("Traits (tick all that describe you)"));
            traitBoxes = new JCheckBox[traits.length];
            for (int i = 0; i < traits.length; i++) {
                traitBoxes[i] = new JCheckBox(traits[i].getDisplayName());
                traitPanel.add(traitBoxes[i]);
            }

            // --- ranked program choices ---
            String[] labels = new String[programs.length + 1];
            labels[0] = "(none)";
            for (int i = 0; i < programs.length; i++) {
                labels[i + 1] = programs[i] + " - " + programs[i].getFullName();
            }
            JPanel choicePanel = new JPanel(new GridBagLayout());
            choicePanel.setBorder(BorderFactory.createTitledBorder(
                    "Program choices (1st = most preferred)"));
            for (int i = 0; i < programs.length; i++) {
                JComboBox<String> combo = new JComboBox<>(labels);
                choiceCombos.add(combo);
                addRow(choicePanel, i, "Choice " + (i + 1) + ":", combo);
            }

            panel = new JPanel(new BorderLayout(0, 8));
            panel.add(details, BorderLayout.NORTH);
            panel.add(traitPanel, BorderLayout.CENTER);
            panel.add(choicePanel, BorderLayout.SOUTH);
        }

        private static void addRow(JPanel p, int row, String label, java.awt.Component field) {
            GridBagConstraints c = new GridBagConstraints();
            c.gridy = row;
            c.insets = new Insets(3, 6, 3, 6);
            c.anchor = GridBagConstraints.WEST;

            c.gridx = 0;
            p.add(new JLabel(label), c);

            c.gridx = 1;
            c.weightx = 1.0;
            c.fill = GridBagConstraints.HORIZONTAL;
            p.add(field, c);
        }

        String number() { return numberField.getText().trim(); }
        String last() { return lastField.getText().trim(); }
        String first() { return firstField.getText().trim(); }
        String middle() { return middleField.getText().trim(); }
        String scoreText() { return scoreField.getText().trim(); }

        List<Trait> selectedTraits() {
            List<Trait> chosen = new ArrayList<>();
            for (int i = 0; i < traits.length; i++) {
                if (traitBoxes[i].isSelected()) {
                    chosen.add(traits[i]);
                }
            }
            return chosen;
        }

        /* Chosen programs in rank order; "(none)" slots are skipped, duplicates dropped. */
        List<Program> selectedPrograms() {
            List<Program> chosen = new ArrayList<>();
            for (JComboBox<String> combo : choiceCombos) {
                int index = combo.getSelectedIndex();
                if (index > 0 && !chosen.contains(programs[index - 1])) {
                    chosen.add(programs[index - 1]);
                }
            }
            return chosen;
        }

        boolean hasDuplicateChoice() {
            List<Program> seen = new ArrayList<>();
            for (JComboBox<String> combo : choiceCombos) {
                int index = combo.getSelectedIndex();
                if (index > 0) {
                    if (seen.contains(programs[index - 1])) {
                        return true;
                    }
                    seen.add(programs[index - 1]);
                }
            }
            return false;
        }

        /* Call only after validation has passed. */
        Applicant toApplicant() {
            String middle = middle();
            Applicant applicant = new Applicant(number(), last(), first(),
                    middle.isEmpty() ? "" : middle.toUpperCase());
            for (Trait t : selectedTraits()) {
                applicant.addTrait(t);
            }
            for (Program p : selectedPrograms()) {
                applicant.addEligibleProgram(p);
            }
            applicant.setCictScore(Double.parseDouble(scoreText()));
            return applicant;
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