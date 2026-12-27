import { useState } from "react";
import { useTranslation } from "react-i18next";
import { useLocation } from "react-router-dom";
import {
  useOfferMutations,
  useOrderMutations,
  useUserMutations,
} from "../hooks/useAdminMutations";
import AdminNavigation from "./AdminNavigation";
import OffersTable from "./OffersTable";
import AddOffer from "./AddOffer";
import UsersTable from "./UsersTable";
import AddUser from "./AddUser";
import OrdersTable from "./OrdersTable";
import GuestOrdersTable from "./GuestOrdersTable.jsx";
import GallerySettings from "./GallerySettings.jsx";
import AuditLogsTable from "./AuditLogsTable.jsx";
import PaymentIncidents from "./PaymentIncidents";
import AdminRefundHistory from "./AdminRefundHistory.jsx";

const AdminPanel = () => {
  const { t } = useTranslation();
  const { state } = useLocation();
  const [activeView, setActiveView] = useState(state?.adminView ?? null);
  const [linkedIncident, setLinkedIncident] = useState(null);
  const [openMenu, setOpenMenu] = useState(null);

  const { addOffer, deleteOffer } = useOfferMutations(() =>
    setActiveView("offers"),
  );
  const { addUser, deleteUser } = useUserMutations(() => setActiveView("users"));
  const { deleteOrder, deleteGuestOrder } = useOrderMutations();

  const selectView = (view, incidentId = null) => {
    setLinkedIncident(incidentId);
    setActiveView(view);
    setOpenMenu(null);
  };

  const openLateIncident = (id) => selectView("late", id);
  const views = {
    offers: <OffersTable onDeleteOffer={deleteOffer} />,
    addOffer: <AddOffer onAddOffer={addOffer} />,
    users: <UsersTable onDeleteUser={deleteUser} />,
    addUser: <AddUser onSubmit={addUser} />,
    orders: (
      <OrdersTable onOpenIncident={openLateIncident} onDeleteOrder={deleteOrder} />
    ),
    guestorders: (
      <GuestOrdersTable
        onOpenIncident={openLateIncident}
        onDeleteGuestOrder={deleteGuestOrder}
      />
    ),
    refundHistory: <AdminRefundHistory onOpenIncident={openLateIncident} />,
    checkout: <PaymentIncidents kind="checkout" />,
    late: <PaymentIncidents kind="late" initialIncidentId={linkedIncident} />,
    gallerysettings: <GallerySettings />,
    auditlogs: <AuditLogsTable />,
  };

  return (
    <div className="admin-panel-wrapper py-4 px-2">
      <div className="text-center mb-4">
        <h2 className="fw-bold">{t("admin.panelTitle")}</h2>

        <p className="text-muted mb-0">{t("admin.panelDesc")}</p>
      </div>

      <AdminNavigation
        activeView={activeView}
        openMenu={openMenu}
        onMenuChange={setOpenMenu}
        onSelect={selectView}
      />

      <div
        className="admin-panel-content mx-auto"
        style={{ maxWidth: "1400px" }}
      >
        {activeView && views[activeView] && (
          <div className="fade-in card shadow p-4 mb-5" key={activeView}>
            {views[activeView]}
          </div>
        )}
      </div>

      <style>
        {`
          .fade-in {
            animation: fadein 0.4s;
          }

          @keyframes fadein {
            from {
              opacity: 0;
              transform: translateY(12px);
            }

            to {
              opacity: 1;
              transform: translateY(0);
            }
          }
        `}
      </style>
    </div>
  );
};

export default AdminPanel;
