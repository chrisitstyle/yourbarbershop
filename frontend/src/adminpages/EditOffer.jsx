import { useLocation, useNavigate } from "react-router-dom";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { updateOffer } from "../api/offerService";
import ButtonSpinner from "../components/common/ButtonSpinner";
import { useTranslation } from "react-i18next";
import OfferForm from "./OfferForm";
import "./styles/AdminForms.css";

const EditOffer = () => {
  const location = useLocation();
  const navigate = useNavigate();
  const offerData = location.state?.offerData;
  const { t } = useTranslation();
  const queryClient = useQueryClient();

  const updateOfferMutation = useMutation({
    mutationFn: (updatedOffer) => updateOffer(offerData.idOffer, updatedOffer),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ["offers"] });

      toast.success(t("admin.messages.editSuccess"));

      navigate("/adminpanel");
    },
  });

  if (!offerData) {
    return (
      <div className="container mt-5">
        <div className="alert alert-danger text-center">
          {t("admin.common.noData")}
        </div>
      </div>
    );
  }

  return (
    <div className="container mt-4">
      <div className="row justify-content-center">
        <div className="col-md-5">
          <div className="card card-accent-top">
            <div className="card-header py-3">
              <h5 className="card-title text-center mb-0 fw-semibold">
                {t("admin.offers.editTitle")}
              </h5>
            </div>

            <div className="card-body p-4">
              <div className="alert alert-warning small mb-4" role="alert">
                <strong>
                  {t("admin.offers.editNoticeTitle")}
                </strong>

                <div className="mt-1">
                  {t("admin.offers.editNoticeDescription")}
                </div>
              </div>

              <OfferForm key={offerData.idOffer} offer={offerData} mutation={updateOfferMutation}>
                <ButtonSpinner
                  type="submit"
                  variant="primary"
                  className="d-block mx-auto px-4"
                  loading={updateOfferMutation.isPending}
                  loadingText={t("admin.common.saving")}
                >
                  {t("admin.common.save")}
                </ButtonSpinner>
              </OfferForm>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
};

export default EditOffer;
