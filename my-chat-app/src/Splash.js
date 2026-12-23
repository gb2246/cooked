import React from "react";
import "./Splash.css";
import cake from "./cake.png";
export default function Splash() {
  return (
    <div className="splash">

      <div className="splash-cake">
        <img src={cake} alt="cake" />
      </div>

      <div className="splash-text">
        Getting your kitchen ready...
      </div>

      <div className="splash-bar-track">
        <div className="splash-bar-fill"></div>
      </div>

    </div>
  );
}