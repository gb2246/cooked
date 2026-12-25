import React, { useState, useEffect } from "react";
import Splash from "./Splash";
import "./App.css";
import avatar from "./avatar-2.png";

const getSessionId = () => {
  let id = localStorage.getItem("sessionId");
  if (!id) {
    id = Date.now().toString();
    localStorage.setItem("sessionId", id);
  }
  return id;
};

/* Turns the AI's simple markdown (**bold**, lists, line breaks) into tidy React elements */
const inline = (text, key) =>
  text.split(/(\*\*[^*]+\*\*)/g).filter(Boolean).map((part, i) =>
    part.startsWith("**") && part.endsWith("**")
      ? <strong key={`${key}-${i}`}>{part.slice(2, -2)}</strong>
      : part.replace(/^#+\s*/, "").replace(/(^|\s)\*(\S[^*]*)\*/g, "$1$2"));

const Formatted = ({ text }) => {
  const blocks = [];
  let list = null;
  String(text || "").split(/\n/).forEach((raw, i) => {
    const line = raw.trim();
    const bullet = line.match(/^[-*•]\s+(.*)/);
    const numbered = line.match(/^(\d+)[.)]\s+(.*)/);
    if (bullet || numbered) {
      const type = bullet ? "ul" : "ol";
      if (!list || list.type !== type) { list = { type, items: [] }; blocks.push(list); }
      list.items.push(inline((bullet || numbered)[bullet ? 1 : 2], `li${i}`));
    } else {
      list = null;
      if (line) blocks.push({ type: "p", content: inline(line, `p${i}`) });
    }
  });
  return blocks.map((b, i) =>
    b.type === "p" ? <p key={i} className="md-p">{b.content}</p>
    : b.type === "ul" ? <ul key={i} className="md-list">{b.items.map((it, j) => <li key={j}>{it}</li>)}</ul>
    : <ol key={i} className="md-list">{b.items.map((it, j) => <li key={j}>{it}</li>)}</ol>);
};

const OPTIONS = {
  sweet:   { label: "Sweet",   emoji: "🍰" },
  savoury: { label: "Savoury", emoji: "🍕" },
  quick:   { label: "Quick",   emoji: "⚡" },
  healthy: { label: "Healthy", emoji: "🥗" }
};

function App() {
  const [showSplash,      setShowSplash]      = useState(true);
  const [user,            setUser]            = useState(JSON.parse(localStorage.getItem("user")));
  const [messages,        setMessages]        = useState([]);
  const [inputText,       setInputText]       = useState("");
  const [isLoading,       setIsLoading]       = useState(false);
  const [email,           setEmail]           = useState("");
  const [password,        setPassword]        = useState("");
  const [name,            setName]            = useState("");
  const [selectedOption,  setSelectedOption]  = useState(null);
  const [diet,            setDiet]            = useState(null);
  const [price,           setPrice]           = useState(null);
  const [allergies,       setAllergies]       = useState([]);
  const [openRecipeId,    setOpenRecipeId]    = useState(null);

  // each logged-in person gets their own chat history, even on a shared device
  const sessionId = user?.userId ? `user-${user.userId}` : getSessionId();
  const BACKEND   = (process.env.REACT_APP_BACKEND_URL || "http://localhost:8080").replace(/\/$/, "");

  /* ================= WAKE THE BACKEND ================= */
  // the free server sleeps when unused; ping it during the splash so it is awake sooner
  useEffect(() => {
    fetch(`${BACKEND}/api/health`).catch(() => {});
  }, [BACKEND]);

  /* ================= SPLASH ================= */
  useEffect(() => {
    const timer = setTimeout(() => setShowSplash(false), 2500);
    return () => clearTimeout(timer);
  }, []);

  /* ================= LOAD HISTORY ================= */
  useEffect(() => {
    if (!user) return;
    fetch(`${BACKEND}/api/history/${sessionId}`)
      .then(res => res.json())
      .then(data => {
        if (!Array.isArray(data)) { setMessages([]); return; }
        setMessages(
          data.map((m, i) => ({
            id:     i,
            text:   m.content,
            sender: m.role === "assistant" ? "ai" : "user"
          }))
        );
      })
      .catch(() => setMessages([]));
  }, [user]);

  if (showSplash) return <Splash />;

  /* ================= HELPERS ================= */
  const toggleAllergy = (item) => {
    setAllergies(prev =>
      prev.includes(item)
        ? prev.filter(a => a !== item)
        : [...prev, item]
    );
  };

  /* ================= AUTH ================= */
  const login = async () => {
    let data;
    try {
      const res = await fetch(`${BACKEND}/api/login`, {
        method:  "POST",
        headers: { "Content-Type": "application/json" },
        body:    JSON.stringify({ email, password })
      });
      data = await res.json();
    } catch {
      alert("The kitchen is waking up (this takes about a minute after a quiet spell). Try again shortly.");
      return;
    }
    if (data.status === "success") {
      localStorage.setItem("user", JSON.stringify(data));
      setUser(data);
    } else {
      alert("Invalid credentials");
    }
  };

  const register = async () => {
    let data;
    try {
      const res = await fetch(`${BACKEND}/api/register`, {
        method:  "POST",
        headers: { "Content-Type": "application/json" },
        body:    JSON.stringify({ name, email, password })
      });
      data = await res.json();
    } catch {
      alert("The kitchen is waking up (this takes about a minute after a quiet spell). Try again shortly.");
      return;
    }
    if (data.status === "success") alert("Account created! Now log in.");
    else alert(data.message || "Couldn't create the account. Try again.");
  };

  /* ================= CHAT ================= */
  const sendMessage = async () => {
    if (!inputText.trim()) return;

    setMessages(m => [...m, { id: Date.now(), text: inputText, sender: "user" }]);
    const msg = inputText;
    setInputText("");
    setIsLoading(true);

    try {
      const res  = await fetch(`${BACKEND}/api/chat`, {
        method:  "POST",
        headers: { "Content-Type": "application/json" },
        body:    JSON.stringify({
          sessionId,
          userId:   user?.userId,
          message:  msg,
          mode:     selectedOption,
          diet,
          price,
          allergies
        })
      });
      const data = await res.json();

      const recipeRes  = await fetch(`${BACKEND}/api/recipe`, {
        method:  "POST",
        headers: { "Content-Type": "application/json" },
        body:    JSON.stringify({
          aiReply: data.response,
          diet,
          mode:    selectedOption,
          price,
          allergies
        })
      });
      const recipeData = await recipeRes.json();

      setMessages(m => [...m, {
        id:     Date.now() + 1,
        text:   data.response,
        sender: "ai",
        recipe: recipeData.recipe !== null ? recipeData.recipe : null
      }]);

    } catch {
      setMessages(m => [...m, {
        id:     Date.now() + 2,
        text:   "Couldn't reach the kitchen. If the site was idle it may still be waking up; send your message again in a minute.",
        sender: "ai"
      }]);
    } finally {
      setIsLoading(false);
    }
  };

  /* ================= UI ================= */
  const headerEmoji = selectedOption ? OPTIONS[selectedOption].emoji : "🍳";

  /* ================= LOGIN SCREEN ================= */
  if (!user) {
    return (
      <div className="login-box">
        <h2 className="brand">🍳 cooked</h2>
        <input
          placeholder="Name (register)"
          onChange={e => setName(e.target.value)}
        />
        <input
          placeholder="Email"
          onChange={e => setEmail(e.target.value)}
        />
        <input
          type="password"
          placeholder="Password"
          onChange={e => setPassword(e.target.value)}
          onKeyDown={e => e.key === "Enter" && login()}
        />
        <div className="auth-buttons">
          <button className="login-btn"   onClick={login}>Login</button>
          <button className="register-btn" onClick={register}>Register</button>
        </div>
      </div>
    );
  }

  /* ================= MAIN APP ================= */
  return (
    <div className="app">

      {/* HEADER */}
      <div className="header">
        <h1 className="brand">{headerEmoji} cooked</h1>
        <button
          className="logout-btn"
          onClick={() => {
            localStorage.removeItem("user");
            setUser(null);
          }}
        >
          Logout
        </button>
      </div>

      {/* MESSAGES */}
      <div className="messages">
        {messages.length === 0 ? (
          <div className="welcome">
            <img src={avatar} alt="avatar" className="welcome-avatar" />
            <p>Let's start cooking!</p>
          </div>
        ) : (
          messages.map(m => (
            <div key={m.id} className={`message ${m.sender}`}>
              <div className="bubble">{m.sender === "ai" ? <Formatted text={m.text} /> : m.text}</div>
              {m.recipe && (
                <div className="recipe-trigger">
                  <button
                    className="view-recipe-btn"
                    onClick={() => setOpenRecipeId(openRecipeId === m.id ? null : m.id)}
                  >
                    {openRecipeId === m.id ? "✕" : "View your recipe card!"}
                  </button>
                </div>
              )}
            </div>
          ))
        )}

        {/* THINKING BUBBLE */}
        {isLoading && (
          <div className="message ai">
            <div className="bubble thinking">...</div>
          </div>
        )}
      </div>

      {/* RECIPE MODAL */}
      {openRecipeId && (() => {
        const msg = messages.find(m => m.id === openRecipeId);
        if (!msg?.recipe) return null;
        return (
          <div className="recipe-overlay" onClick={() => setOpenRecipeId(null)}>
            <div className="recipe-card" onClick={e => e.stopPropagation()}>

              <button className="recipe-close" onClick={() => setOpenRecipeId(null)}>✕</button>

              <div className="recipe-header">
                <span className="recipe-emoji">{msg.recipe.emoji}</span>
                <h3>{msg.recipe.name}</h3>
              </div>

              <div className="recipe-meta">
                <span>⏱ {msg.recipe.time}</span>
                <span>👨‍🍳 {msg.recipe.diff}</span>
                <span>🍽 {msg.recipe.serv} servings</span>
              </div>

              <div className="recipe-section">
                <p className="recipe-label">Ingredients</p>
                <ul>
                  {(msg.recipe.ingr || []).map((item, idx) => (
                    <li key={idx}>{item}</li>
                  ))}
                </ul>
              </div>

              <div className="recipe-section">
                <p className="recipe-label">Steps</p>
                <ol>
                  {(msg.recipe.steps || []).map((step, idx) => (
                    <li key={idx}>{step}</li>
                  ))}
                </ol>
              </div>

            </div>
          </div>
        );
      })()}

      {/* INPUT */}
      <div className="input-area">
        <input
          value={inputText}
          onChange={e => setInputText(e.target.value)}
          onKeyDown={e => e.key === "Enter" && sendMessage()}
          placeholder={
            selectedOption
              ? `${OPTIONS[selectedOption].emoji} ${OPTIONS[selectedOption].label} idea...`
              : "Type a message..."
          }
        />
        <button onClick={sendMessage}>
          {isLoading ? "..." : "Send"}
        </button>
      </div>

      {/* DIET OPTIONS */}
      <div className="options-bar">
        <button className={`option ${diet === "veg"    ? "active" : ""}`} onClick={() => setDiet(d => d === "veg" ? null : "veg")}>🥦 Veg</button>
        <button className={`option ${diet === "vegan"  ? "active" : ""}`} onClick={() => setDiet(d => d === "vegan" ? null : "vegan")}>🌱 Vegan</button>
        <button className={`option ${diet === "nonveg" ? "active" : ""}`} onClick={() => setDiet(d => d === "nonveg" ? null : "nonveg")}>🍗 Non-Veg</button>
      </div>

      {/* PRICE OPTIONS */}
      <div className="options-bar">
        <button className={`option ${price === "budget"   ? "active" : ""}`} onClick={() => setPrice(p => p === "budget" ? null : "budget")}>🪙 Budget</button>
        <button className={`option ${price === "moderate" ? "active" : ""}`} onClick={() => setPrice(p => p === "moderate" ? null : "moderate")}>💵 Moderate</button>
        <button className={`option ${price === "premium"  ? "active" : ""}`} onClick={() => setPrice(p => p === "premium" ? null : "premium")}>💸 Premium</button>
      </div>

      {/* ALLERGY OPTIONS */}
      <div className="options-bar">
        <button className={`option ${allergies.includes("nuts")  ? "active" : ""}`} onClick={() => toggleAllergy("nuts")}>🥜 No Nuts</button>
        <button className={`option ${allergies.includes("dairy") ? "active" : ""}`} onClick={() => toggleAllergy("dairy")}>🥛 No Dairy</button>
        <button className={`option ${allergies.includes("soy")   ? "active" : ""}`} onClick={() => toggleAllergy("soy")}>🌱 No Soy</button>
      </div>

      {/* MODE OPTIONS */}
      <div className="options-bar">
        {Object.keys(OPTIONS).map(key => (
          <button
            key={key}
            className={`option ${selectedOption === key ? "active" : ""}`}
            onClick={() => setSelectedOption(o => o === key ? null : key)}
          >
            {OPTIONS[key].emoji} {OPTIONS[key].label}
          </button>
        ))}
      </div>

    </div>
  );
}
export default App;