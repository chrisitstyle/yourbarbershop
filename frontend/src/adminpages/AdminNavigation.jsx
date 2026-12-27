import { useEffect, useRef } from "react";
import { FontAwesomeIcon } from "@fortawesome/react-fontawesome";
import {
  faScissors,
  faUser,
  faCalendarCheck,
  faImages,
  faClipboardList,
  faMoneyBillTransfer,
} from "@fortawesome/free-solid-svg-icons";
import { useTranslation } from "react-i18next";
import { NavLink } from "react-router-dom";
import { CalendarDays } from "lucide-react";

const menus = [
  {
    icon: faScissors,
    label: "admin.menu.offers",
    actions: [
      { view: "offers", label: "admin.actions.showOffers" },
      { view: "addOffer", label: "admin.actions.addOffer" },
    ],
  },
  {
    icon: faUser,
    label: "admin.menu.users",
    actions: [
      { view: "users", label: "admin.actions.showUsers" },
      { view: "addUser", label: "admin.actions.addUser" },
    ],
  },
  {
    icon: faCalendarCheck,
    label: "admin.menu.orders",
    actions: [
      { view: "orders", label: "admin.actions.showUserOrders" },
      { view: "guestorders", label: "admin.actions.showGuestOrders" },
    ],
  },
  {
    icon: faMoneyBillTransfer,
    label: "admin.menu.payments",
    actions: [
      { view: "refundHistory", label: "admin.actions.showRefundHistory" },
      { view: "checkout", label: "admin.incidents.checkout" },
      { view: "late", label: "admin.incidents.late" },
    ],
  },
  {
    icon: faImages,
    label: "admin.menu.gallery",
    actions: [{ view: "gallerysettings", label: "admin.actions.gallerySettings" }],
  },
  {
    icon: faClipboardList,
    label: "admin.menu.audit",
    actions: [{ view: "auditlogs", label: "admin.actions.showAudit" }],
  },
];

const AdminNavigation = ({ activeView, openMenu, onMenuChange, onSelect }) => {
  const { t } = useTranslation();
  const menuBarRef = useRef(null);

  useEffect(() => {
    if (openMenu === null) {
      return undefined;
    }

    const handleOutsideClick = (event) => {
      if (menuBarRef.current && !menuBarRef.current.contains(event.target)) {
        onMenuChange(null);
      }
    };

    const handleEscapeKey = (event) => {
      if (event.key === "Escape") {
        onMenuChange(null);
      }
    };

    document.addEventListener("mousedown", handleOutsideClick);
    document.addEventListener("keydown", handleEscapeKey);

    return () => {
      document.removeEventListener("mousedown", handleOutsideClick);
      document.removeEventListener("keydown", handleEscapeKey);
    };
  }, [openMenu, onMenuChange]);

  return (
    <div
      className="d-flex flex-wrap justify-content-center gap-3 mb-4"
      ref={menuBarRef}
    >
      <NavLink to="/adminpanel/calendar" className={({ isActive }) => "admin-menu-button" + (isActive ? " active" : "")}>
        <CalendarDays size={16} className="me-2" aria-hidden="true" />
        {t("admin.appointmentCalendar.title")}
      </NavLink>
      {menus.map((menu, menuIndex) => {
        const isActive = menu.actions.some(
          (action) => action.view === activeView,
        );

        const isOpen = openMenu === menuIndex;

        return (
          <div
            className={`dropdown${isOpen ? " show" : ""}`}
            key={menu.label}
          >
            <button
              type="button"
              aria-haspopup="true"
              aria-expanded={isOpen}
              className={`admin-menu-button dropdown-toggle${
                isActive ? " active" : ""
              }`}
              onClick={() => onMenuChange(isOpen ? null : menuIndex)}
            >
              <FontAwesomeIcon
                icon={menu.icon}
                className="me-2"
                aria-hidden="true"
              />
              {t(menu.label)}
            </button>

            <div className={`dropdown-menu${isOpen ? " show" : ""}`}>
              {menu.actions.map((action) => (
                <button
                  key={action.view}
                  type="button"
                  className={`dropdown-item${
                    action.view === activeView ? " active" : ""
                  }`}
                  onClick={() => onSelect(action.view)}
                >
                  {t(action.label)}
                </button>
              ))}
            </div>
          </div>
        );
      })}
    </div>
  );
};

export default AdminNavigation;
