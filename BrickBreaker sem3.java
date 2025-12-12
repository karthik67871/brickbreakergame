import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.util.Arrays;
import java.awt.geom.Ellipse2D;

class BrickBreaker extends JFrame {
    private final GamePanel panel;

    public BrickBreaker() {
        panel = new GamePanel();
        add(panel);
        setTitle("Brick Breaker Game");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        // Make the window decorated so the title/minimize/close buttons appear.
        // Keep it maximized so it fills the screen but still shows window controls.
        setUndecorated(false);
        setResizable(true);
        setExtendedState(JFrame.MAXIMIZED_BOTH);
        setVisible(true);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new BrickBreaker());
    }
}

class GamePanel extends JPanel implements ActionListener {
    private static final boolean DEBUG = true;
    private boolean play = false;
    private int score = 0;
    private int totalBricks = 21;

    private final Timer timer;
    private final int delay = 8;

    private int playerX = 310;
    private double paddlePos = 310.0;
    private double ballPosX = 120;
    private double ballPosY = 350;
    private double ballVelX = -1;
    private double ballVelY = -2;

    // Shared sizes so drawing and collision use the same values
    private final int paddleWidth = 100;
    private final int paddleHeight = 8;
    private final int paddleYOffset = 50; // distance from bottom
    private final int ballDiameter = 20;
    private double launchSpeed = 5.0;
    // Maximum horizontal component of velocity as a fraction of total speed (75%)
    private final double maxHorizontalPercent = 0.75;
    // Paddle movement smoothing
    private double paddleVel = 0.0;
    private final double paddleAccel = 2.5; // stronger acceleration per tick when key pressed
    private final double paddleFriction = 0.92; // gentler friction for smoother stopping
    private boolean moveLeftPressed = false;
    private boolean moveRightPressed = false;
    // Difficulty / level
    // 0 = Easy, 1 = Medium, 2 = Hard
    private int level = 0;
    private boolean hardMode = false;
    private int hardStepCounter = 0;
    private final int hardStepInterval = 150; // ticks between downward steps
    private final int hardStepPixels = 6; // pixels to move bricks down each step
    private double speedMultiplier = 1.0;
    private boolean holdingBall = false;
    private boolean initialized = false;
    private int lives = 3;
    private boolean gameOver = false;
    // Hard mode speed reduction factor (reduce by 20%)
    private final double hardModeSpeedFactor = 0.8;

    private MapGenerator map;

    public GamePanel() {
        map = new MapGenerator(3, 7);
        setFocusable(true);
        setFocusTraversalKeysEnabled(false);

        // Ask user for difficulty before the game starts
        Object[] options = {"Easy", "Medium", "Hard"};
        int choice = JOptionPane.showOptionDialog(null,
                "Select difficulty level:",
                "Choose Level",
                JOptionPane.DEFAULT_OPTION,
                JOptionPane.QUESTION_MESSAGE,
                null,
                options,
                options[0]);
        // Apply requested multipliers per mode first:
        // Easy: +50% => 1.5x, Medium: +110% => 2.1x, Hard: +200% => 3.0x
        if (choice == 1) {
            level = 1; // Medium
            launchSpeed = 5.0 * 2.1; // increase by 110%
            speedMultiplier = 2.1;
        } else if (choice == 2) {
            level = 2; // Hard
            hardMode = true;
            launchSpeed = 5.0 * 3.0; // increase by 200%
            speedMultiplier = 3.0;
        } else {
            level = 0; // Easy (default)
            launchSpeed = 5.0 * 1.5; // increase by 50%
            speedMultiplier = 1.5;
        }

        // Global extra increase requested: increase ball movement speed by 50% in each mode
        double extraGlobalMultiplier = 1.5;
        speedMultiplier *= extraGlobalMultiplier;
        launchSpeed *= extraGlobalMultiplier;

        // Reduce ball speed by 30% as requested (apply to both launchSpeed and multiplier)
        double reductionFactor = 0.7; // reduce by 30%
        speedMultiplier *= reductionFactor;
        launchSpeed *= reductionFactor;

        // Apply another 30% reduction to ball speeds as requested
        double extraReduction = 0.7;
        speedMultiplier *= extraReduction;
        launchSpeed *= extraReduction;

        // Key bindings (avoid leaking 'this' from constructor via KeyListener)
        InputMap im = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = getActionMap();
        // Use press/release bindings for smooth continuous movement
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0, false), "startRight");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, 0, true), "stopRight");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0, false), "startLeft");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, 0, true), "stopLeft");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "restart");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "exit");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, false), "holdPress");
        im.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, 0, true), "holdRelease");

        am.put("startRight", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                moveRightPressed = true;
            }
        });

        am.put("stopRight", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                moveRightPressed = false;
            }
        });

        am.put("startLeft", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                moveLeftPressed = true;
            }
        });

        am.put("stopLeft", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                moveLeftPressed = false;
            }
        });

        am.put("restart", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (!play) {
                    play = true;
                    // Ensure we're not left in a "holding" state when restarting
                    holdingBall = false;
                    // Use launchSpeed (which already includes multipliers) for consistent restart velocity
                    ballVelX = -launchSpeed / 2.0;
                    ballVelY = -launchSpeed;
                    // Apply hard-mode reduction to launched velocities
                    if (hardMode) {
                        ballVelX *= hardModeSpeedFactor;
                        ballVelY *= hardModeSpeedFactor;
                    }
                    // center paddle and ball based on current size (if available)
                    int w = getWidth();
                    int h = getHeight();
                    if (w > 0) playerX = Math.max(10, (w - paddleWidth) / 2);
                    paddlePos = playerX;
                    if (w > 0) ballPosX = playerX + (paddleWidth / 2) - (ballDiameter / 2);
                    if (h > 0) ballPosY = h - paddleYOffset - paddleHeight - ballDiameter - 1;
                    // reset game state
                    score = 0;
                    totalBricks = 21;
                    map = new MapGenerator(3, 7);
                    // reset lives and gameOver when restarting
                    lives = 3;
                    gameOver = false;
                    repaint();
                }
            }
        });
        am.put("exit", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                Window w = SwingUtilities.getWindowAncestor(GamePanel.this);
                if (w != null) w.dispose();
            }
        });
        am.put("holdPress", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                holdingBall = true;
                play = false;
                ballVelX = 0;
                ballVelY = 0;
                int paddleY = getHeight() - paddleYOffset;
                ballPosX = playerX + (paddleWidth / 2.0) - (ballDiameter / 2.0);
                ballPosY = paddleY - ballDiameter - 1;
                repaint();
            }
        });

        am.put("holdRelease", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                holdingBall = false;
                // Launch straight up using launchSpeed (launchSpeed already includes difficulty/global multipliers)
                ballVelX = 0;
                ballVelY = -launchSpeed;
                if (hardMode) ballVelY *= hardModeSpeedFactor;
                play = true;
            }
        });
        timer = new Timer(delay, this);
        timer.start();

        // Ensure initial centering after the panel has a size
        SwingUtilities.invokeLater(() -> {
            int w = getWidth();
            int h = getHeight();
            if (w > 0 && h > 0) {
                playerX = Math.max(10, (w - paddleWidth) / 2);
                paddlePos = playerX;
                ballPosX = playerX + (paddleWidth / 2) - (ballDiameter / 2);
                ballPosY = h - paddleYOffset - paddleHeight - ballDiameter - 1;
                initialized = true;
            }
            repaint();
        });
    }

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        int w = getWidth();
        int h = getHeight();

        Graphics2D g2 = (Graphics2D) g;
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

        // Background (fill whole panel)
        g.setColor(Color.black);
        g.fillRect(0, 0, w, h);

        // Update map dimensions and draw
        map.updateDimensions(w, h);
        map.draw(g2);

        // Borders
        g.setColor(Color.yellow);
        g.fillRect(0, 0, 3, h);
        g.fillRect(0, 0, w, 3);
        g.fillRect(w - 3, 0, 3, h);

        // Scores
        g.setColor(Color.white);
        g.setFont(new Font("Serif", Font.BOLD, 25));
        g.drawString("" + score, 590, 30);

        // Ensure initial positions are centered when first painted
        if (!initialized) {
            playerX = Math.max(10, (w - paddleWidth) / 2);
            ballPosX = Math.max(10, (w / 2) - (ballDiameter / 2));
            ballPosY = h - paddleYOffset - 100;
            initialized = true;
        }

        // Paddle
        int paddleY = h - paddleYOffset;
        // Clamp playerX within bounds
        playerX = Math.max(10, Math.min(playerX, w - paddleWidth - 10));
        g.setColor(Color.green);
        g.fillRect(playerX, paddleY, paddleWidth, paddleHeight);

        // Ball (color cycles as score increases)
        Color[] ballColors = {Color.yellow, Color.orange, Color.red, Color.magenta, Color.cyan, Color.green, Color.blue};
        int ballColorIndex = 0;
        if (score > 0) ballColorIndex = (score / 5) % ballColors.length;
        g2.setColor(ballColors[ballColorIndex]);
        g2.fill(new Ellipse2D.Double(ballPosX, ballPosY, ballDiameter, ballDiameter));

        // Debug overlay: draw ball/paddle bounds and coordinates
        if (DEBUG) {
            g2.setColor(Color.white);
            g2.draw(new Ellipse2D.Double(ballPosX, ballPosY, ballDiameter, ballDiameter));
            int paddleYdebug = h - paddleYOffset;
            g2.drawRect(playerX, paddleYdebug, paddleWidth, paddleHeight);
            g2.setFont(new Font("Monospaced", Font.PLAIN, 12));
            g2.drawString("ball: (" + ballPosX + "," + ballPosY + ")", 10, 40);
            g2.drawString("paddle: (" + playerX + "," + paddleYdebug + ")", 10, 55);
        }

        // Lives display (hearts) top-right
        StringBuilder hearts = new StringBuilder();
        for (int i = 0; i < lives; i++) hearts.append("\u2665 ");
        g2.setFont(new Font("Serif", Font.BOLD, 20));
        g2.setColor(Color.red);
        int heartsWidth = g2.getFontMetrics().stringWidth(hearts.toString());
        g2.drawString(hearts.toString(), Math.max(10, w - heartsWidth - 20), 30);

        // Game Over message when lives exhausted
        if (gameOver) {
            g.setColor(Color.RED);
            g.setFont(new Font("Serif", Font.BOLD, 30));
            g.drawString("Game Over, Score: " + score, 190, 300);

            g.setFont(new Font("Serif", Font.BOLD, 20));
            g.drawString("Press Enter to Restart", 230, 350);
        }

        // Win
        if (totalBricks == 0) {
            play = false;
            ballVelX = 0;
            ballVelY = 0;
            g.setColor(Color.GREEN);
            g.setFont(new Font("Serif", Font.BOLD, 30));
            g.drawString("You Won!", 260, 300);

            g.setFont(new Font("Serif", Font.BOLD, 20));
            g.drawString("Press Enter to Restart", 230, 350);
        }
    }

    @Override
    public void actionPerformed(ActionEvent e) {
        timer.start();
        // Update paddle velocity & position for smooth movement (runs regardless of `play`)
        double maxSpeed = Math.max(12.0, getWidth() / 40.0);
        if (moveLeftPressed && !moveRightPressed) {
            paddleVel -= paddleAccel;
        } else if (moveRightPressed && !moveLeftPressed) {
            paddleVel += paddleAccel;
        } else {
            paddleVel *= paddleFriction;
            if (Math.abs(paddleVel) < 0.02) paddleVel = 0;
        }
        // clamp velocity
        paddleVel = Math.max(-maxSpeed, Math.min(maxSpeed, paddleVel));
        // apply to paddle position (use double for smoothness)
        paddlePos += paddleVel;
        // clamp to bounds
        double leftBound = 10;
        double rightBound = getWidth() - paddleWidth - 10;
        paddlePos = Math.max(leftBound, Math.min(rightBound, paddlePos));
        playerX = (int) Math.round(paddlePos);
        // if holding the ball, keep it attached
        if (holdingBall) {
            ballPosX = paddlePos + (paddleWidth / 2.0) - (ballDiameter / 2.0);
        }

        // Hard mode: periodically move bricks downward towards the paddle
        if (hardMode) {
            hardStepCounter++;
            if (hardStepCounter >= hardStepInterval) {
                map.stepDown(hardStepPixels);
                hardStepCounter = 0;
            }
        }

        if (play) {
            // Ball - paddle collision (use dynamic paddle position/sizes)
            int paddleY = getHeight() - paddleYOffset;
            Rectangle paddleRect = new Rectangle(playerX, paddleY, paddleWidth, paddleHeight);
            Rectangle ballRect = new Rectangle((int) ballPosX, (int) ballPosY, ballDiameter, ballDiameter);
            if (ballRect.intersects(paddleRect)) {
                if (holdingBall) {
                    // keep ball attached to paddle
                    ballVelX = 0;
                    ballVelY = 0;
                    ballPosX = playerX + (paddleWidth / 2.0) - (ballDiameter / 2.0);
                    ballPosY = paddleY - ballDiameter - 1;
                } else {
                    // Angle-based reflection limited to a maximum horizontal fraction
                    // Only reflect if the ball is moving downward; this prevents
                    // accidental re-attachment or sticking when the ball is already
                    // overlapping the paddle while moving up.
                    if (ballVelY > 0) {
                        double paddleCenter = playerX + paddleWidth / 2.0;
                        double ballCenterX = ballPosX + ballDiameter / 2.0;
                        double relative = (ballCenterX - paddleCenter) / (paddleWidth / 2.0); // -1 .. 1
                        relative = Math.max(-1.0, Math.min(1.0, relative));

                        // Preserve current speed magnitude (or fallback to launchSpeed)
                        double speed = Math.hypot(ballVelX, ballVelY);
                        if (speed < 0.1) {
                            // when falling back to launchSpeed, account for hard-mode reduction
                            speed = hardMode ? launchSpeed * hardModeSpeedFactor : launchSpeed;
                        }

                        // Limit horizontal component to maxHorizontalPercent of speed
                        double newBallVelX = relative * maxHorizontalPercent * speed;
                        // Vertical component takes the remaining magnitude (going upwards)
                        double newBallVelY = -Math.sqrt(Math.max(0, speed * speed - newBallVelX * newBallVelX));

                        ballVelX = newBallVelX;
                        ballVelY = newBallVelY;
                        // Nudge the ball just above the paddle to avoid repeated intersections
                        ballPosY = paddleY - ballDiameter - 1;
                    } else {
                        // If somehow overlapping while moving up, nudge it above the paddle
                        ballPosY = paddleY - ballDiameter - 1;
                    }
                }
            }

            // Ball - brick collision
            A: for (int i = 0; i < map.map.length; i++) {
                for (int j = 0; j < map.map[0].length; j++) {
                    if (map.map[i][j] > 0) {
                        int brickX = j * map.brickWidth + map.getLeftMargin();
                        int brickY = i * map.brickHeight + map.getTopMargin();
                        int brickWidth = map.brickWidth;
                        int brickHeight = map.brickHeight;

                        Rectangle rect = new Rectangle(brickX, brickY, brickWidth, brickHeight);
                        Rectangle ballRect2 = new Rectangle((int) ballPosX, (int) ballPosY, ballDiameter, ballDiameter);

                        if (ballRect2.intersects(rect)) {
                            map.setBrickValue(0, i, j);
                            totalBricks--;
                            score += 5;

                            // Ball hits brick from left or right
                            if (ballPosX + ballDiameter - 1 <= rect.x || ballPosX + 1 >= rect.x + rect.width) {
                                ballVelX = -ballVelX;
                            } else {
                                ballVelY = -ballVelY;
                            }

                            break A;
                        }
                    }
                }
            }

            ballPosX += ballVelX;
            ballPosY += ballVelY;

            // Left, right wall (use panel width)
            int pw = getWidth();
            if (ballPosX < 0) ballVelX = -ballVelX;
            if (ballPosX > pw - ballDiameter) ballVelX = -ballVelX;
            if (ballPosY < 0) ballVelY = -ballVelY;
            // Ball fell below the paddle -> lose a life
            int ph = getHeight();
            if (ballPosY > ph - ballDiameter - 10) {
                // lose a life
                lives--;
                play = false;
                ballVelX = 0;
                ballVelY = 0;
                // reset ball on paddle
                int w = getWidth();
                if (w > 0) playerX = Math.max(10, (w - paddleWidth) / 2);
                paddlePos = playerX;
                ballPosX = playerX + (paddleWidth / 2.0) - (ballDiameter / 2.0);
                ballPosY = ph - paddleYOffset - paddleHeight - ballDiameter - 1;
                holdingBall = true;
                if (lives <= 0) {
                    gameOver = true;
                }
            }
        }

        repaint();
    }

    
    public void moveRight() {
        int step = Math.max(20, getWidth() / 20);
        paddlePos += step;
        double rightBound = Math.max(10, getWidth() - paddleWidth - 10);
        paddlePos = Math.min(paddlePos, rightBound);
        playerX = (int) Math.round(paddlePos);
        if (holdingBall) {
            ballPosX = paddlePos + (paddleWidth / 2.0) - (ballDiameter / 2.0);
        }
    }

    public void moveLeft() {
        int step = Math.max(20, getWidth() / 20);
        paddlePos -= step;
        paddlePos = Math.max(paddlePos, 10);
        playerX = (int) Math.round(paddlePos);
        if (holdingBall) {
            ballPosX = paddlePos + (paddleWidth / 2.0) - (ballDiameter / 2.0);
        }
    }

    
}

class MapGenerator {
    public int[][] map;
    public int brickWidth;
    public int brickHeight;
    private final int rows;
    private final int cols;
    private int leftMargin = 80;
    private int topMargin = 50;
    // Additional downward offset for hard difficulty (bricks move towards paddle)
    private int dropOffset = 0;

    public MapGenerator(int row, int col) {
        rows = row;
        cols = col;
        map = new int[row][col];
        for (int[] r : map) {
            Arrays.fill(r, 1);
        }
        // brickWidth/brickHeight will be set in updateDimensions
        brickWidth = 0;
        brickHeight = 0;
    }

    public void updateDimensions(int panelWidth, int panelHeight) {
        // Keep horizontal margins similar to original: left+right ~= 160
        brickWidth = Math.max(1, (panelWidth - 160) / cols);
        // Use top third of panel for bricks area similar to original layout
        brickHeight = Math.max(1, (panelHeight / 3) / rows);
        // center the bricks horizontally
        int totalBricksWidth = brickWidth * cols;
        leftMargin = Math.max(20, (panelWidth - totalBricksWidth) / 2);
        // keep a fixed top margin
        topMargin = Math.max(20, panelHeight / 12);
    }

    public int getLeftMargin() {
        return leftMargin;
    }

    public int getTopMargin() {
        return topMargin + dropOffset;
    }

    public void stepDown(int pixels) {
        dropOffset += pixels;
    }

    public void draw(Graphics2D g) {
        Color[] colors = {Color.red, Color.orange, Color.yellow, Color.green, Color.cyan, Color.magenta, Color.pink};
        for (int i = 0; i < rows; i++) {
            Color rowColor = colors[i % colors.length];
            for (int j = 0; j < cols; j++) {
                if (map[i][j] > 0) {
                    int x = j * brickWidth + leftMargin;
                    int y = i * brickHeight + topMargin;
                    g.setColor(rowColor);
                    g.fillRect(x, y, brickWidth, brickHeight);

                    g.setStroke(new BasicStroke(3));
                    g.setColor(Color.black);
                    g.drawRect(x, y, brickWidth, brickHeight);
                }
            }
        }
    }

    public void setBrickValue(int value, int row, int col) {
        map[row][col] = value;
    }
}