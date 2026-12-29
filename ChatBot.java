import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import javax.swing.*;

public class ChatBot {

    // One trained question with its answer
    static class Faq {
        String question, answer;
        Set<String> words;
        Faq(String question, String answer, Set<String> words) {
            this.question = question;
            this.answer = answer;
            this.words = words;
        }
    }

    // What the bot understood, shown in the side panel
    static class Result {
        String reply, keywords = "-", matched = "-", fixed = "-";
        int confidence;
    }

    private static final String FILE = "learned.txt";
    private final List<Faq> faqs = new ArrayList<>();
    private final Set<String> vocabulary = new HashSet<>();
    private String unknownQuestion;   // waiting to be taught
    private Faq suggestion;           // waiting for "yes"

    private static final Set<String> STOP_WORDS = new HashSet<>(Arrays.asList(
            "a", "an", "the", "is", "are", "am", "do", "does", "can", "i", "you", "my", "me",
            "what", "when", "where", "how", "who", "of", "to", "in", "for", "on", "at",
            "any", "tell", "please", "about", "there", "will", "be", "we", "your", "have", "has", "get"));

    private static final Map<String, String> SYNONYMS = new HashMap<>();
    static {
        String[] pairs = {"timing:time", "timming:time", "hour:time", "schedule:time",
                "clg:college", "lib:library", "examination:exam", "test:exam", "job:placement",
                "recruitment:placement", "accommodation:hostel", "apply:admission",
                "hey:hello", "hi:hello", "thank:thanks"};
        for (String pair : pairs) {
            String[] p = pair.split(":");
            SYNONYMS.put(p[0], p[1]);
        }
    }

    public ChatBot() {
        train("hello", "Hello! How can I help you?");
        train("how are you", "I am fine, thank you. How can I help you?");
        train("your name", "I am College Help Bot.");
        train("college timings", "College runs from 9 AM to 4 PM.");
        train("library timings", "The library is open from 8 AM to 6 PM.");
        train("college fees", "Please contact the accounts office for fee details.");
        train("exam date", "Exam dates are posted on the college notice board.");
        train("exam results", "Results are published on the college website.");
        train("minimum attendance", "You need at least 75% attendance.");
        train("hostel facility", "Yes, hostel facility is available for students.");
        train("bus facility", "Yes, college buses are available.");
        train("canteen timings", "The canteen is open from 8 AM to 5 PM.");
        train("placement training", "The placement cell conducts training for students.");
        train("courses offered", "We offer courses in Engineering, Science and Management.");
        train("admission process", "Apply online or visit the admission office.");
        train("scholarship", "Contact the college office for scholarship details.");
        train("thanks", "You are welcome!");
        train("bye", "Goodbye! Have a nice day.");
        vocabulary.addAll(SYNONYMS.keySet());
        loadLearned();
    }

    private void train(String question, String answer) {
        Set<String> words = process(question, null);
        faqs.add(new Faq(question, answer, words));
        vocabulary.addAll(words);
    }

    // NLP: clean, split, remove stop words, fix spelling, find root word, apply synonyms
    private Set<String> process(String text, List<String> corrections) {
        String clean = text.toLowerCase().replaceAll("[^a-z0-9 ]", " ").trim();
        Set<String> words = new LinkedHashSet<>();
        for (String word : clean.split("\\s+")) {
            if (word.isEmpty() || STOP_WORDS.contains(word)) {
                continue;
            }
            String root = root(word);
            if (corrections != null && !vocabulary.contains(root) && !vocabulary.contains(word)) {
                String close = closestWord(root);
                if (close != null) {
                    corrections.add(word + " -> " + close);
                    root = close;
                }
            }
            words.add(SYNONYMS.getOrDefault(root, root));
        }
        if (words.isEmpty() && !clean.isEmpty()) {
            words.addAll(Arrays.asList(clean.split("\\s+")));
        }
        return words;
    }

    private String root(String word) {
        if (word.length() > 3 && word.endsWith("s") && !word.endsWith("ss")
                && !word.equals("thanks")) {
            return word.substring(0, word.length() - 1);
        }
        return word;
    }

    // Spelling correction: find a known word that is only 1 or 2 letters different
    private String closestWord(String word) {
        if (word.length() < 4) {
            return null;
        }
        int best = word.length() >= 7 ? 3 : 2;
        String found = null;
        for (String known : vocabulary) {
            int d = distance(word, known);
            if (d < best) {
                best = d;
                found = known;
            }
        }
        return found;
    }

    private int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) d[i][0] = i;
        for (int j = 0; j <= b.length(); j++) d[0][j] = j;
        for (int i = 1; i <= a.length(); i++) {
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(d[i - 1][j - 1] + cost,
                        Math.min(d[i - 1][j] + 1, d[i][j - 1] + 1));
            }
        }
        return d[a.length()][b.length()];
    }

    public Result ask(String input) {
        Result r = new Result();
        String lower = input.trim().toLowerCase();

        // Learning: "teach: answer" saves the answer for the last unknown question
        if (lower.startsWith("teach:")) {
            String answer = input.trim().substring(6).trim();
            if (unknownQuestion == null || answer.isEmpty()) {
                r.reply = "First ask me something I don't know, then type  teach: the answer";
            } else {
                train(unknownQuestion, answer);
                save(unknownQuestion, answer);
                r.reply = "Thank you! I learned it. Ask me again.";
                unknownQuestion = null;
            }
            return r;
        }

        if (suggestion != null && lower.equals("yes")) {
            r.reply = suggestion.answer;
            r.matched = suggestion.question;
            r.confidence = 100;
            suggestion = null;
            unknownQuestion = null;
            return r;
        }
        suggestion = null;

        List<String> corrections = new ArrayList<>();
        Set<String> user = process(input, corrections);
        Faq best = null;
        double bestScore = 0;
        for (Faq faq : faqs) {
            Set<String> common = new HashSet<>(user);
            common.retainAll(faq.words);
            int total = user.size() + faq.words.size();
            double score = total == 0 ? 0 : 2.0 * common.size() / total;
            if (score > bestScore) {
                bestScore = score;
                best = faq;
            }
        }

        r.keywords = String.join(", ", user);
        if (!corrections.isEmpty()) r.fixed = String.join(", ", corrections);
        r.confidence = (int) Math.round(bestScore * 100);

        if (bestScore >= 0.6) {
            r.reply = best.answer;
            r.matched = best.question;
            unknownQuestion = null;
        } else {
            unknownQuestion = input.trim();
            if (best != null && bestScore >= 0.3) {
                suggestion = best;
                r.matched = best.question;
                r.reply = "Did you mean \"" + best.question + "\"? Type yes, or teach me with  teach: the answer";
            } else {
                r.reply = "I don't know that yet. Teach me by typing  teach: the answer";
            }
        }
        return r;
    }

    private void save(String question, String answer) {
        try {
            Files.write(Paths.get(FILE),
                    Collections.singletonList(question.replace('\t', ' ') + "\t" + answer),
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.out.println("Could not save: " + e.getMessage());
        }
    }

    private void loadLearned() {
        if (!Files.exists(Paths.get(FILE))) return;
        try {
            for (String line : Files.readAllLines(Paths.get(FILE), StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", 2);
                if (p.length == 2) train(p[0], p[1]);
            }
        } catch (IOException e) {
            System.out.println("Could not load: " + e.getMessage());
        }
    }

    // ---------------- GUI ----------------

    private static final Color DARK = new Color(24, 28, 54);
    private static final Color PURPLE = new Color(108, 92, 231);
    private static final Color BACK = new Color(244, 245, 251);

    private final JPanel chat = new JPanel();
    private final JScrollPane scroll = new JScrollPane(chat);
    private final JTextField field = new JTextField();
    private final JLabel fixedLabel = value();
    private final JLabel keywordLabel = value();
    private final JLabel matchedLabel = value();
    private final JProgressBar bar = new JProgressBar(0, 100);

    private static JLabel value() {
        JLabel label = new JLabel("-");
        label.setForeground(Color.WHITE);
        label.setFont(new Font("SansSerif", Font.PLAIN, 13));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    // A rounded chat bubble
    private void addBubble(String text, boolean fromUser) {
        String safe = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        JLabel label = new JLabel() {
            @Override
            protected void paintComponent(Graphics g) {
                Graphics2D g2 = (Graphics2D) g.create();
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setColor(getBackground());
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 22, 22);
                g2.dispose();
                super.paintComponent(g);
            }
        };
        label.setText(text.length() > 34
                ? "<html><body style='width:230px'>" + safe + "</body></html>"
                : "<html>" + safe + "</html>");
        label.setFont(new Font("SansSerif", Font.PLAIN, 14));
        label.setBorder(BorderFactory.createEmptyBorder(9, 14, 9, 14));
        label.setBackground(fromUser ? PURPLE : Color.WHITE);
        label.setForeground(fromUser ? Color.WHITE : DARK);

        JPanel row = new JPanel(new FlowLayout(fromUser ? FlowLayout.RIGHT : FlowLayout.LEFT, 10, 4)) {
            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        row.setOpaque(false);
        row.add(label);
        chat.add(row);
        chat.revalidate();
        SwingUtilities.invokeLater(() ->
                scroll.getVerticalScrollBar().setValue(scroll.getVerticalScrollBar().getMaximum()));
    }

    private boolean typing;   // true while the bot is "typing"

    private void send(String text) {
        String message = text.trim();
        if (message.isEmpty() || typing) return;
        typing = true;
        addBubble(message, true);
        field.setText("");
        addBubble("Bot is typing...", false);

        javax.swing.Timer timer = new javax.swing.Timer(900, e -> {
            chat.remove(chat.getComponentCount() - 1);   // remove "typing..."
            Result r = ask(message);
            addBubble(r.reply, false);
            fixedLabel.setText("<html>" + r.fixed.replace("->", "&rarr;").replace(", ", "<br>") + "</html>");
            keywordLabel.setText("<html><body style='width:150px'>" + r.keywords + "</body></html>");
            matchedLabel.setText("<html><body style='width:150px'>" + r.matched.replace("<", "&lt;") + "</body></html>");
            bar.setValue(r.confidence);
            typing = false;
            field.requestFocusInWindow();
        });
        timer.setRepeats(false);
        timer.start();
    }

    private JPanel brainPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(DARK);
        panel.setBorder(BorderFactory.createEmptyBorder(18, 16, 18, 16));
        panel.setPreferredSize(new Dimension(210, 0));

        String[] titles = {"SPELLING FIXED", "KEYWORDS", "MATCHED QUESTION"};
        JLabel[] values = {fixedLabel, keywordLabel, matchedLabel};
        panel.add(heading("BOT BRAIN", 17, Color.WHITE));
        for (int i = 0; i < titles.length; i++) {
            panel.add(Box.createVerticalStrut(20));
            panel.add(heading(titles[i], 11, new Color(160, 165, 210)));
            panel.add(Box.createVerticalStrut(4));
            panel.add(values[i]);
        }
        panel.add(Box.createVerticalStrut(20));
        panel.add(heading("CONFIDENCE", 11, new Color(160, 165, 210)));
        panel.add(Box.createVerticalStrut(6));
        bar.setStringPainted(true);
        bar.setForeground(new Color(0, 184, 148));
        bar.setAlignmentX(Component.LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(178, 20));
        panel.add(bar);
        return panel;
    }

    private JLabel heading(String text, int size, Color color) {
        JLabel label = new JLabel(text);
        label.setFont(new Font("SansSerif", Font.BOLD, size));
        label.setForeground(color);
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        return label;
    }

    private JButton button(String text) {
        JButton b = new JButton(text);
        b.setBackground(Color.WHITE);
        b.setForeground(PURPLE);
        b.setFocusPainted(false);
        return b;
    }

    private JFrame showWindow() {
        JFrame frame = new JFrame("College Help Bot");

        JLabel header = heading("  College Help Bot  |  online", 18, Color.WHITE);
        header.setOpaque(true);
        header.setBackground(PURPLE);
        header.setBorder(BorderFactory.createEmptyBorder(14, 6, 14, 6));

        chat.setLayout(new BoxLayout(chat, BoxLayout.Y_AXIS));
        chat.setBackground(BACK);
        scroll.setBorder(null);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        JPanel quick = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 6));
        String[][] topics = {{"Timings", "college timings"}, {"Fees", "college fees"},
                {"Exams", "exam date"}, {"Placements", "placement training"}};
        for (String[] t : topics) {
            JButton b = button(t[0]);
            b.addActionListener(e -> send(t[1]));
            quick.add(b);
        }

        JButton sendButton = button("Send");
        sendButton.addActionListener(e -> send(field.getText()));
        field.addActionListener(e -> send(field.getText()));
        field.setFont(new Font("SansSerif", Font.PLAIN, 15));

        JPanel inputRow = new JPanel(new BorderLayout(6, 0));
        inputRow.setBorder(BorderFactory.createEmptyBorder(0, 10, 10, 10));
        inputRow.add(field, BorderLayout.CENTER);
        inputRow.add(sendButton, BorderLayout.EAST);

        JPanel bottom = new JPanel(new BorderLayout());
        bottom.add(quick, BorderLayout.NORTH);
        bottom.add(inputRow, BorderLayout.SOUTH);

        JPanel left = new JPanel(new BorderLayout());
        left.add(header, BorderLayout.NORTH);
        left.add(scroll, BorderLayout.CENTER);
        left.add(bottom, BorderLayout.SOUTH);

        frame.add(left, BorderLayout.CENTER);
        frame.add(brainPanel(), BorderLayout.EAST);
        frame.setSize(720, 580);
        frame.setLocationRelativeTo(null);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setVisible(true);
        addBubble("Hi! Ask me anything about college.", false);
        field.requestFocusInWindow();
        return frame;
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new ChatBot().showWindow());
    }
}