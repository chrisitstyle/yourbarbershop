import { useNavigate } from "react-router-dom";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import ButtonSpinner from "../components/common/ButtonSpinner";
import { useTranslation } from "react-i18next";
import OfferForm from "./OfferForm";
import "./styles/AdminForms.css";

const AddOffer = ({ onAddOffer }) => {
  const navigate = useNavigate();
  const { t } = useTranslation();
  const queryClient = useQueryClient();

  const addOfferMutation = useMutation({
    mutationFn: (newOffer) => onAddOffer(newOffer),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["offers"] });
      toast.success(t("admin.messages.addOfferSuccess"));
      navigate("/adminpanel");
    },
  });

  return (
    <div className="container mt-4">
      <div className="row justify-content-center">
        <div className="col-md-5">
          <div className="card card-accent-top">
            <div className="card-header py-3">
              <h5 className="card-title text-center mb-0 fw-semibold">
                {t("admin.offers.addTitle")}
              </h5>
            </div>

            <div className="card-body p-4">
              <OfferForm mutation={addOfferMutation}>
                <ButtonSpinner
                  type="submit"
                  variant="primary"
                  loading={addOfferMutation.isPending}
                  loadingText={t("admin.common.adding")}
                  className="d-block mx-auto px-4"
                >
                  {t("admin.offers.addBtn")}
                </ButtonSpinner>
              </OfferForm>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};

export default AddOffer;
